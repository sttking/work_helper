package com.daquv.quviagent.group;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PersonAliasSetting;
import com.daquv.quviagent.support.PersonTags;

/**
 * 사람을 별칭으로 찾고 글 속의 사람을 태그({@link PersonTags})로 세운다. 별칭은 표시 이름, 계정 id 와 그 {@code @} 앞부분, 그리고 배포가
 * 별칭으로 정한 Request Attribute 의 값이다. 쓸 수 있는 계정만, 그 가운데 Group 이 {@link GroupFeature#MESSAGES} 를 끄지 않은 사람만 안다.
 *
 * <p>별칭으로 정한 속성의 값은 로그인한 모두와 모델에게 보인다 — 그래서 정하는 것은 속성을 다루는 Access Admin 이다.
 */
@Service
public class PersonDirectory {

    private static final int ALIAS_MAX = 100;
    // 설정 한 줄의 글이 드는 칸의 길이.
    private static final int ATTRIBUTES_MAX = 255;
    // 한 사람으로 정해지지 않는 별칭의 자리.
    private static final String SEVERAL = "";
    // 에이전트를 부르는 이름의 자리 — 계정 id 에는 줄바꿈이 없다.
    private static final String AGENT = "\n";
    // 코드 속의 '@' 는 사람이 아니다(@Override).
    private static final Pattern KEPT = Pattern.compile("```[\\s\\S]*?```|`[^`\\n]*`|" + PersonTags.TAG.pattern());

    private final Accounts accounts;
    private final KeptAttributes attributes;
    private final PersonAliasSetting setting;
    private final AuditLog audit;
    private final Memberships memberships;

    PersonDirectory(Accounts accounts, KeptAttributes attributes, PersonAliasSetting setting, AuditLog audit,
                    Memberships memberships) {
        this.accounts = accounts;
        this.attributes = attributes;
        this.setting = setting;
        this.audit = audit;
        this.memberships = memberships;
    }

    /** @param also 별칭으로 정한 속성의 값 */
    public record Known(String id, String name, List<String> also) {
    }

    private record Entry(Known known, String note) {
    }

    // ===== 찾기 =====

    /**
     * 별칭에 {@code query} 가 든 사람 — 온전히 같은 것이 먼저, 그다음 이름에 들었거나 id·속성 값이 그것으로 시작하는 것, 나머지 순이고 그
     * 안에서는 이름 순이다. 빈 글은 모두다.
     */
    public List<Known> find(String query, String except, int limit) {
        String q = query == null ? "" : fold(query);
        return people().stream().map(Entry::known).filter(k -> !k.id().equals(except) && rank(k, q) < 3)
                .sorted(Comparator.comparingInt((Known k) -> rank(k, q)).thenComparing(Known::name)
                        .thenComparing(Known::id)).limit(limit).toList();
    }

    private static int rank(Known k, String q) {
        List<String> aliases = aliases(k);
        if (aliases.contains(q)) {
            return 0;
        }
        String name = fold(k.name());
        if (name.contains(q) || aliases.stream().anyMatch(a -> a.startsWith(q))) {
            return 1;
        }
        return aliases.stream().anyMatch(a -> a.contains(q)) ? 2 : 3;
    }

    // ===== 태그 =====

    /**
     * 글 속의 태그를 지금의 이름과 별칭으로 다시 쓰고, 글자로 친 {@code @별칭} 은 한 사람으로 정해질 때만 태그로 바꾼다. 쓸 수 없는 계정의
     * 태그는 {@code @이름} 글자가 된다. 코드 속의 것은 그대로다. 두 번 불러도 같은 글이다.
     *
     * @param writer    쓰는 사람 — 사람 찾기가 꺼진 사람의 글에는 태그가 서지 않는다
     * @param notPeople 사람이 아니라 에이전트를 부르는 이름 — 같은 별칭이나 그 앞부분만 같은 별칭의 사람이 있어도 태그로 바꾸지
     *                  않는다
     */
    public String tagged(String text, String writer, Collection<String> notPeople) {
        if (text == null || text.indexOf('@') < 0) {
            return text;
        }
        Map<String, Entry> byId = new HashMap<>();
        Map<String, String> owners = new HashMap<>();
        for (Entry e : memberships.isOff(GroupFeature.MESSAGES, writer) ? List.<Entry>of() : people()) {
            byId.put(e.known().id(), e);
            aliases(e.known()).forEach(a -> owners.merge(a, e.known().id(), (x, y) -> x.equals(y) ? x : SEVERAL));
        }
        notPeople.stream().filter(n -> n != null).map(PersonDirectory::fold).forEach(n -> owners.put(n, AGENT));
        List<Integer> lengths = new ArrayList<>(owners.keySet().stream().map(String::length)
                .collect(Collectors.toCollection(TreeSet::new)).descendingSet());

        StringBuilder out = new StringBuilder();
        Matcher kept = KEPT.matcher(text);
        int from = 0;
        while (kept.find()) {
            typed(text, from, kept.start(), byId, owners, lengths, out);
            Matcher tag = PersonTags.TAG.matcher(kept.group());
            if (tag.matches()) {
                Entry e = byId.get(PersonTags.idOf(tag));
                out.append(e == null ? "@" + tag.group(1) : tag(e));
            } else {
                out.append(kept.group());
            }
            from = kept.end();
        }
        typed(text, from, text.length(), byId, owners, lengths, out);
        return out.toString();
    }

    private static void typed(String text, int from, int to, Map<String, Entry> byId, Map<String, String> owners,
                              List<Integer> lengths, StringBuilder out) {
        int done = from;
        for (int at = text.indexOf('@', from); at >= 0 && at < to; at = text.indexOf('@', at + 1)) {
            if (at < done || at > 0 && !mayPrecede(text.codePointBefore(at))) {
                continue;
            }
            for (int length : lengths) {
                int end = at + 1 + length;
                String owner = end > to ? null : owners.get(text.substring(at + 1, end).toLowerCase(Locale.ROOT));
                if (owner == null || !(AGENT.equals(owner) ? agentEndsHere(text, end) : endsHere(text, end))) {
                    continue;
                }
                // 가장 긴 것이 여러 사람의 것이거나 에이전트의 이름이면 짧은 것으로 넘겨짚지 않는다.
                if (!SEVERAL.equals(owner) && !AGENT.equals(owner)) {
                    out.append(text, done, at).append(tag(byId.get(owner)));
                    done = end;
                }
                break;
            }
        }
        out.append(text, done, to);
    }

    // 메일(a@b)과 주소(/@b) 속의 '@' 는 태그가 아니다.
    private static boolean mayPrecede(int c) {
        return !Character.isLetterOrDigit(c) && "_-./@+%".indexOf(c) < 0;
    }

    // 로마자 별칭 뒤에는 한글 조사가 바로 붙을 수 있다(@ada에게). 한글 이름 뒤의 글자는 이름의 이어짐일 수 있어 끝으로 보지 않는다.
    private static boolean endsHere(String text, int end) {
        if (end == text.length()) {
            return true;
        }
        int next = text.codePointAt(end);
        if (next == '_' || next == '-' || next == '/') {
            return false;
        }
        boolean latin = text.codePointBefore(end) < 0x80;
        if (next == '.' || next == '@') {
            int after = end + 1;
            return after >= text.length() || !Character.isLetterOrDigit(text.codePointAt(after));
        }
        return !Character.isLetterOrDigit(next) || latin && next >= 0x80;
    }

    // 에이전트는 이름 바로 뒤에 이 글자가 와도 불린다(SessionService.mentions).
    private static boolean agentEndsHere(String text, int end) {
        return endsHere(text, end) || "./@".indexOf(text.codePointAt(end)) >= 0;
    }

    private static String tag(Entry e) {
        return PersonTags.of(e.known().id(), e.known().name(), e.note());
    }

    // ===== 별칭 =====

    private List<Entry> people() {
        Map<String, List<KeptAttributes.Kept>> held = attributes.named(setting.attributes());
        List<Entry> out = new ArrayList<>();
        Map<String, String> names = accounts.usableNames();
        Set<String> unseen = memberships.withFeatureOff(GroupFeature.MESSAGES, names.keySet());
        names.forEach((id, name) -> {
            if (unseen.contains(id)) {
                return;
            }
            List<KeptAttributes.Kept> kept = held.getOrDefault(id, List.of());
            List<String> also = kept.stream().flatMap(k -> k.values().stream()).map(PersonDirectory::handle)
                    .filter(v -> !v.isEmpty()).distinct().toList();
            String note = kept.stream().map(k -> k.name() + ": " + String.join(", ", k.values()))
                    .collect(Collectors.joining("; "));
            out.add(new Entry(new Known(id, name == null || name.isBlank() ? id : name.strip(), also), note));
        });
        return out;
    }

    private static List<String> aliases(Known k) {
        Set<String> out = new LinkedHashSet<>();
        out.add(fold(k.name()));
        out.add(fold(k.id()));
        int domain = k.id().indexOf('@');
        if (domain > 0) {
            out.add(fold(k.id().substring(0, domain)));
        }
        k.also().forEach(a -> out.add(fold(a)));
        return List.copyOf(out);
    }

    private static String handle(String value) {
        String v = value.strip();
        v = v.startsWith("@") ? v.substring(1) : v;
        return v.length() > ALIAS_MAX ? "" : v;
    }

    private static String fold(String alias) {
        return alias.strip().toLowerCase(Locale.ROOT);
    }

    // ===== 별칭으로 쓸 속성을 정한다 — Access Admin =====

    public List<String> aliasAttributes(String actor) {
        requireAccessAdmin(actor);
        return setting.attributes();
    }

    public List<String> changeAliasAttributes(String actor, List<String> names) {
        requireAccessAdmin(actor);
        List<String> next = names.stream().map(String::strip).filter(n -> !n.isEmpty()).distinct().toList();
        if (String.join(",", next).length() > ATTRIBUTES_MAX) {
            throw GroupRejected.invalid("the names are at most " + ATTRIBUTES_MAX + " characters together");
        }
        next.forEach(KeptAttributes::checkName);
        if (!next.equals(setting.attributes())) {
            setting.change(actor, next);
            audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SETTING_CHANGED,
                    "setting:people.aliasAttributes", null, String.join(",", next), null, null));
        }
        return next;
    }

    public boolean mayChangeAliases(String person) {
        return accounts.usable(person).map(a -> a.roles().contains(Role.ACCESS_ADMIN)).orElse(false);
    }

    private void requireAccessAdmin(String actor) {
        if (!mayChangeAliases(actor)) {
            throw GroupRejected.forbidden("only an Access Admin chooses which Request Attributes find a person");
        }
    }
}
