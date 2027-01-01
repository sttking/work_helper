package com.daquv.quviagent.group;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.issuer.AccessTokens;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * 계정이 지닌 Request Attribute — IdP(SCIM·로그인의 클레임)나 Access Admin 이 준다. 한 이름에 둘이 있으면 IdP 의 것이 서고(표기만 다른
 * 이름도 한 이름이다), 토큰은 서는 값을 그 이름의 최상위 클레임으로 싣는다.
 *
 * <p>불변식: 토큰의 프로토콜 클레임과 quring 의 클레임(PID-C1)과 겹치는 이름은 지니지 않는다 — 이름을 접어(글자·숫자만, 소문자) 견준다.
 * 데이터 쪽은 이름을 접어 Request Attribute 로 읽으므로, 표기만 다른 이름이 신원 클레임 행세를 하지 못하게. 값은 글 하나이거나 글의
 * 목록이다.
 */
@Service
public class KeptAttributes {

    private static final Pattern NAME = Pattern.compile(JoinCondition.NAME);
    private static final int MAX_NAME = 100;
    private static final int MAX_VALUE = 1000;
    private static final int MAX_VALUES = 100;
    private static final Set<String> RESERVED = folded(AccessTokens.RESERVED_CLAIMS);

    private final QuringUserAttributeRepository rows;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    // Memberships 가 이 기능을 읽으므로 생성 때 잡지 않고 잴 때 찾는다.
    private final ObjectProvider<Memberships> memberships;

    KeptAttributes(QuringUserAttributeRepository rows, AuditLog audit, PlatformTransactionManager txm,
                   ApplicationEventPublisher events, ObjectProvider<Memberships> memberships) {
        this.rows = rows;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.events = events;
        this.memberships = memberships;
    }

    /** 이름 하나의 값 — {@code list} 면 목록으로 주어진 것이다(값이 하나여도). */
    public record Kept(String name, List<String> values, boolean list, AttributeSource source) {

        Object claim() {
            return list ? List.copyOf(values) : values.get(0);
        }
    }

    // ===== 읽기 =====

    /** 서는 값만 — 한 이름에 IdP 의 것과 Access Admin 의 것이 있으면 IdP 의 것이다. 이름 순. */
    public List<Kept> of(String userId) {
        return standing(rows.findByUserId(userId));
    }

    /** 토큰의 최상위 클레임 — 이름 → 글 또는 글의 목록. */
    public Map<String, Object> claims(String userId) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Kept k : of(userId)) {
            if (!reserved(k.name())) {
                out.put(k.name(), k.claim());
            }
        }
        return out;
    }

    /** 가입 조건이 읽는 모양 — 접은 이름 → 값 목록. 접어서 겹치는 두 이름은 둘 다 버린다(quvi-data 의 Request Attribute 와 같다). */
    Map<String, List<String>> forJudging(String userId) {
        return judged(of(userId));
    }

    /** 여러 계정의 {@link #forJudging} — 사람 목록을 한 번에 판정할 때. */
    Map<String, Map<String, List<String>>> forJudging(Collection<String> userIds) {
        Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();
        byUser(userIds).forEach((user, list) -> {
            list.sort((x, y) -> {
                int c = x.getName().compareTo(y.getName());
                return c != 0 ? c : Integer.compare(x.getValueNo(), y.getValueNo());
            });
            out.put(user, judged(standing(list)));
        });
        return out;
    }

    /** 그 이름들의 서는 값 — 계정 id → 이름 순. 지닌 것이 없는 계정은 빠진다. */
    Map<String, List<Kept>> named(Collection<String> names) {
        Set<String> holders = new LinkedHashSet<>();
        if (!names.isEmpty()) {
            rows.findByNames(names).forEach(a -> holders.add(a.getUserId()));
        }
        Map<String, List<Kept>> out = new LinkedHashMap<>();
        // 그 이름의 줄만 보면 IdP 가 다른 표기로 준 것을 놓치므로, 지닌 사람의 줄을 다 읽어 서는 값을 고른다.
        byUser(holders).forEach((user, list) -> {
            List<Kept> held = standing(list).stream().filter(k -> names.contains(k.name())).toList();
            if (!held.isEmpty()) {
                out.put(user, held);
            }
        });
        return out;
    }

    private Map<String, List<QuringUserAttribute>> byUser(Collection<String> userIds) {
        Map<String, List<QuringUserAttribute>> out = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>(userIds);
        for (int from = 0; from < ids.size(); from += 500) {
            for (QuringUserAttribute a : rows.findByUserIds(ids.subList(from, Math.min(from + 500, ids.size())))) {
                out.computeIfAbsent(a.getUserId(), k -> new ArrayList<>()).add(a);
            }
        }
        return out;
    }

    // ===== Access Admin 의 바꿈 — 부르는 쪽이 Access Admin 인지 본다 =====

    /**
     * 이름 하나를 Access Admin 의 값으로 둔다 — 글이면 글 하나, 목록이면 그 목록이다.
     *
     * @param value {@code String} 또는 {@code List<String>}
     */
    public Kept set(String actor, String userId, String name, Object value) {
        String clean = name == null ? "" : name.strip();
        List<String> values;
        boolean list;
        try {
            checkName(clean);
            if (value instanceof String text) {
                values = List.of(text);
                list = false;
            } else if (value instanceof List<?> items && items.stream().allMatch(String.class::isInstance)) {
                values = items.stream().map(String.class::cast).toList();
                list = true;
            } else {
                throw GroupRejected.invalid("a Request Attribute's value is a string or a list of strings");
            }
            checkValues(values);
            requireGivesSelfNothing(actor, userId, clean, values, list);
        } catch (GroupRejected e) {
            refused(actor, userId, e.code());
            throw e;
        }
        tx.executeWithoutResult(s -> {
            requireNotIdpGiven(userId, clean);
            rows.deleteName(userId, clean, AttributeSource.ADMIN);
            write(userId, clean, values, list, AttributeSource.ADMIN, actor);
        });
        changed(actor, userId, "set");
        return new Kept(clean, values, list, AttributeSource.ADMIN);
    }

    /** Access Admin 이 준 이름 하나를 걷는다 — IdP 가 준 이름은 걷지 못한다. 없는 이름이면 아무것도 하지 않는다. */
    public void remove(String actor, String userId, String name) {
        String clean = name == null ? "" : name.strip();
        try {
            requireGivesSelfNothing(actor, userId, clean, List.of(), false);
        } catch (GroupRejected e) {
            refused(actor, userId, e.code());
            throw e;
        }
        tx.executeWithoutResult(s -> {
            requireNotIdpGiven(userId, clean);
            rows.deleteName(userId, clean, AttributeSource.ADMIN);
        });
        changed(actor, userId, "remove");
    }

    // ===== IdP 가 준 값 — SCIM·IdP 로그인이 부른다 =====

    /** IdP 가 이번에 준 것으로 그 계정의 IdP 몫을 통째로 바꾼다 — {@link #replaceFromIdp(String, Map, Set)} 에 남길 이름이 없다. */
    public List<String> replaceFromIdp(String userId, Map<String, ?> given) {
        return replaceFromIdp(userId, given, Set.of());
    }

    /**
     * IdP 가 이번에 준 것으로 그 계정의 IdP 몫을 바꾼다. 받지 못할 이름이나 값은 버리고 그 사실만 남긴다(값은 싣지 않는다). 바뀐 것이 없으면
     * 아무것도 쓰지 않는다.
     *
     * @param given        이름 → 글 또는 글의 목록. 다른 모양의 값은 버린다
     * @param othersNames  IdP 의 다른 길(SCIM 과 로그인의 클레임은 서로의 다른 길이다)이 주는 이름 — 이번에 주지 않았으면 그 줄은 남는다.
     *                     그 밖의 이름은 이번에 주지 않았으면 걷힌다
     * @return 버린 이름
     */
    public List<String> replaceFromIdp(String userId, Map<String, ?> given, Set<String> othersNames) {
        List<String> dropped = new ArrayList<>();
        Map<String, List<String>> kept = new TreeMap<>();
        Map<String, Boolean> listed = new LinkedHashMap<>();
        given.forEach((name, value) -> {
            String clean = name == null ? "" : name.strip();
            try {
                checkName(clean);
                if (value instanceof String text) {
                    checkValues(List.of(text));
                    kept.put(clean, List.of(text));
                    listed.put(clean, false);
                } else if (value instanceof List<?> items && items.stream().allMatch(String.class::isInstance)) {
                    List<String> values = items.stream().map(String.class::cast).toList();
                    checkValues(values);
                    kept.put(clean, values);
                    listed.put(clean, true);
                } else {
                    throw GroupRejected.invalid("not a string or a list of strings");
                }
            } catch (GroupRejected e) {
                dropped.add(clean);
                audit.record(new AuditEntry(Instant.now(), null, null, userId,
                        AuditEntry.Action.REQUEST_ATTRIBUTE_REFUSED, "idp", null, e.code(), null, null));
            }
        });
        boolean[] changed = new boolean[1];
        tx.executeWithoutResult(s -> {
            Map<String, List<QuringUserAttribute>> before = new TreeMap<>();
            rows.findByUserId(userId).stream().filter(a -> a.getSource() == AttributeSource.IDP)
                    .forEach(a -> before.computeIfAbsent(a.getName(), k -> new ArrayList<>()).add(a));
            for (String name : before.keySet()) {
                if (!kept.containsKey(name) && !othersNames.contains(name)) {
                    rows.deleteName(userId, name, AttributeSource.IDP);
                    changed[0] = true;
                }
            }
            kept.forEach((name, values) -> {
                List<QuringUserAttribute> stored = before.get(name);
                Kept was = stored == null ? null : kept(name, stored, AttributeSource.IDP);
                if (was == null || !was.values().equals(values) || was.list() != listed.get(name)) {
                    rows.deleteName(userId, name, AttributeSource.IDP);
                    write(userId, name, values, listed.get(name), AttributeSource.IDP, "idp");
                    changed[0] = true;
                }
            });
        });
        if (changed[0]) {
            events.publishEvent(new GroupsChanged());
        }
        return dropped;
    }

    // ===== 계정 삭제 =====

    void accountDeleted(String userId) {
        rows.deleteByUserId(userId);
    }

    // ===== 도우미 =====

    // 자기 속성으로 가입 조건을 채우는 것은 자기를 Group 에 넣는 것과 같다 — Access Admin 이 남에게 여는 데이터를 자기에게 열지 않게,
    // 그 바꿈 뒤의 자기 Universe 가 지금보다 늘면 거절한다(PID-I27 row 3).
    private void requireGivesSelfNothing(String actor, String userId, String name, List<String> values, boolean list) {
        if (!userId.equals(actor)) {
            return;
        }
        List<QuringUserAttribute> after = new ArrayList<>();
        for (QuringUserAttribute a : rows.findByUserId(userId)) {
            if (a.getSource() != AttributeSource.ADMIN || !a.getName().equals(name)) {
                after.add(a);
            }
        }
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        for (int i = 0; i < values.size(); i++) {
            after.add(new QuringUserAttribute(userId, name, values.get(i), i, list, AttributeSource.ADMIN, actor,
                    at));
        }
        Memberships reach = memberships.getObject();
        if (!reach.universesOf(userId).containsAll(reach.universesOf(userId, judged(standing(after))))) {
            throw GroupRejected.forbidden("an Access Admin does not give itself a Universe through a Group");
        }
    }

    private void requireNotIdpGiven(String userId, String name) {
        String folded = JoinCondition.normalize(name);
        if (rows.findByUserId(userId).stream().anyMatch(a -> a.getSource() == AttributeSource.IDP
                && JoinCondition.normalize(a.getName()).equals(folded))) {
            throw new GroupRejected("attribute.idpGiven", 409,
                    "the IdP gives this account that name; it changes only from the IdP");
        }
    }

    private void write(String userId, String name, List<String> values, boolean list, AttributeSource source,
                       String by) {
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        for (int i = 0; i < values.size(); i++) {
            rows.save(new QuringUserAttribute(userId, name, values.get(i), i, list, source, by, at));
        }
    }

    private static List<Kept> standing(List<QuringUserAttribute> all) {
        Map<String, List<QuringUserAttribute>> idp = new TreeMap<>();
        Map<String, List<QuringUserAttribute>> admin = new TreeMap<>();
        for (QuringUserAttribute a : all) {
            if (a.getSource() == AttributeSource.UNREAD) {
                continue;
            }
            (a.getSource() == AttributeSource.IDP ? idp : admin).computeIfAbsent(a.getName(), k -> new ArrayList<>())
                    .add(a);
        }
        Set<String> idpNames = folded(idp.keySet());
        Map<String, Kept> out = new TreeMap<>();
        admin.forEach((name, list) -> {
            if (!idpNames.contains(JoinCondition.normalize(name))) {
                out.put(name, kept(name, list, AttributeSource.ADMIN));
            }
        });
        idp.forEach((name, list) -> out.put(name, kept(name, list, AttributeSource.IDP)));
        return List.copyOf(out.values());
    }

    private static Kept kept(String name, List<QuringUserAttribute> list, AttributeSource source) {
        List<QuringUserAttribute> sorted = new ArrayList<>(list);
        sorted.sort((x, y) -> Integer.compare(x.getValueNo(), y.getValueNo()));
        boolean listed = sorted.stream().anyMatch(a -> Boolean.TRUE.equals(a.getMultiValued())) || sorted.size() > 1;
        return new Kept(name, sorted.stream().map(QuringUserAttribute::getValue).toList(), listed, source);
    }

    private static Map<String, List<String>> judged(List<Kept> kept) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        Set<String> collided = new HashSet<>();
        for (Kept k : kept) {
            String key = JoinCondition.normalize(k.name());
            if (key.isEmpty()) {
                continue;
            }
            if (out.containsKey(key)) {
                collided.add(key);
                continue;
            }
            out.put(key, List.copyOf(k.values()));
        }
        collided.forEach(out::remove);
        return out;
    }

    static void checkName(String name) {
        if (name.isEmpty() || name.length() > MAX_NAME || !NAME.matcher(name).matches()) {
            throw GroupRejected.invalid("a Request Attribute's name is 1 to " + MAX_NAME
                    + " letters, digits or _ . : -");
        }
        if (reserved(name)) {
            throw new GroupRejected("attribute.reservedName", 400,
                    "that name is a claim the token already carries; a Request Attribute cannot take it");
        }
    }

    private static void checkValues(List<String> values) {
        if (values.size() > MAX_VALUES) {
            throw GroupRejected.invalid("a Request Attribute holds at most " + MAX_VALUES + " values");
        }
        for (String v : values) {
            if (v == null || v.length() > MAX_VALUE) {
                throw GroupRejected.invalid("a Request Attribute's value is at most " + MAX_VALUE + " characters");
            }
        }
    }

    static boolean reserved(String name) {
        return RESERVED.contains(JoinCondition.normalize(name));
    }

    private static Set<String> folded(Collection<String> names) {
        Set<String> out = new HashSet<>();
        names.forEach(n -> out.add(JoinCondition.normalize(n)));
        return Set.copyOf(out);
    }

    private void changed(String actor, String userId, String kind) {
        events.publishEvent(new GroupsChanged());
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.REQUEST_ATTRIBUTE_CHANGED,
                "user:" + userId, null, kind, null, null));
    }

    private void refused(String actor, String userId, String code) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.REQUEST_ATTRIBUTE_REFUSED,
                "user:" + userId, null, code, null, null));
    }
}
