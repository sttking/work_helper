package com.daquv.quviagent.group;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * Group 을 읽고 바꾸는 자리 — 누가 무엇을 할 수 있는지는 바꿀 때마다 그 순간의 계정으로 잰다(PID-I27). Group 은 역할·Custom Role·
 * Permission 을 주지 않는다: 닿는 Universe·좁히는 것·나누는 memory·skill 과 모은 사람뿐이다.
 *
 * <p>불변식: IdP group 의 이름과 구성원은 IdP 만 바꾼다. 가입 조건은 quring group 에만 선다. Access Admin 은 자기에게 Universe 를 더하는
 * 바꿈을 하지 못한다 — 남에게 데이터를 여는 사람이 그 데이터를 다루지 않게. 바뀐 것은 따로 기억하지 않는다: 다음 토큰이 그때의 구성원을
 * 읽는다.
 */
@Service
public class Groups {

    private static final int MAX_NAME = 255;
    private static final int MAX_CONDITION = 4000;
    private static final int MAX_RESTRICTION = 200;

    private final QuringGroupRepository groups;
    private final QuringGroupMemberRepository members;
    private final QuringGroupUniverseRepository links;
    private final QuringGroupRestrictionRepository restrictions;
    private final GroupLimits limits;
    private final QuringSignupCodeGroupRepository codeGroups;
    private final Memberships memberships;
    private final Accounts accounts;
    private final Permissions permissions;
    // Group 의 것을 지우는 기능이 Group 을 읽으므로 생성 때 잡지 않고 지울 때 찾는다.
    private final ObjectProvider<GroupDeletions> deletions;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;

    Groups(QuringGroupRepository groups, QuringGroupMemberRepository members,
           QuringGroupUniverseRepository links, QuringGroupRestrictionRepository restrictions, GroupLimits limits,
           QuringSignupCodeGroupRepository codeGroups, Memberships memberships, Accounts accounts,
           Permissions permissions, ObjectProvider<GroupDeletions> deletions, AuditLog audit,
           PlatformTransactionManager txm, ApplicationEventPublisher events) {
        this.groups = groups;
        this.members = members;
        this.links = links;
        this.restrictions = restrictions;
        this.limits = limits;
        this.codeGroups = codeGroups;
        this.memberships = memberships;
        this.accounts = accounts;
        this.permissions = permissions;
        this.deletions = deletions;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.events = events;
    }

    // ===== 다른 기능이 읽는 것 =====

    /** 살아 있는 Group 하나. */
    public Optional<QuringGroup> live(Long groupId) {
        return groupId == null ? Optional.empty() : groups.findLive(groupId);
    }

    /** 살아 있는 Group 의 이름 — id → 이름, 이름 순. */
    public Map<Long, String> liveNames() {
        Map<Long, String> out = new LinkedHashMap<>();
        groups.findAllLive().forEach(g -> out.put(g.getGroupId(), g.getName()));
        return out;
    }

    /** 어떤 Group 이든 하나라도 닿는 Universe — 작은 id 부터. quring 은 Universe 의 이름을 갖지 않으므로 이것이 quring 이 아는 Universe 의 전부다. */
    public List<Long> linkedUniverses() {
        Set<Long> out = new TreeSet<>();
        links.findAll().forEach(l -> out.add(l.getUniverseId()));
        return List.copyOf(out);
    }

    /** 그 Universe 에 닿는 살아 있는 Group 의 id — 작은 id 부터. */
    public List<Long> linkedTo(Long universeId) {
        return links.findAll().stream().filter(l -> l.getUniverseId().equals(universeId)).map(QuringGroupUniverse::getGroupId)
                .filter(id -> live(id).isPresent()).sorted().toList();
    }

    /** 첫 기동이 그 Universe 를 위해 만든 살아 있는 Group — 지웠으면 비어 있다. */
    public Optional<QuringGroup> madeFor(Long universeId) {
        return groups.findLiveMadeFor(universeId);
    }

    // ===== 읽기 =====

    public GroupsApi.GroupList list(String actor) {
        Account caller = usable(actor);
        boolean wide = holds(caller, Role.ACCESS_ADMIN) || holds(caller, Role.SYSTEM_ADMIN);
        Set<Long> mine = new LinkedHashSet<>(memberships.groupsOf(actor));
        List<GroupsApi.Group> items = new ArrayList<>();
        Map<Long, Set<Long>> linked = linksByGroup();
        for (QuringGroup g : groups.findAllLive()) {
            Set<Long> reached = linked.getOrDefault(g.getGroupId(), Set.of());
            if (wide || holds(caller, Role.UNIVERSE_ADMIN) && reached.stream().anyMatch(caller::reaches)) {
                items.add(view(g, reached));
            } else if (mine.contains(g.getGroupId())) {
                items.add(new GroupsApi.Group(String.valueOf(g.getGroupId()), g.getName(), null, null, null, null,
                        null, null, null, null, null));
            }
        }
        return new GroupsApi.GroupList(items, holds(caller, Role.ACCESS_ADMIN),
                holds(caller, Role.ACCESS_ADMIN) || holds(caller, Role.SYSTEM_ADMIN),
                permissions.holds(actor, GroupPermissions.GROUP_RESTRICTION_WRITE));
    }

    public GroupsApi.Group read(String actor, String id) {
        Account caller = usable(actor);
        QuringGroup g = require(id);
        Set<Long> reached = linksOf(g.getGroupId());
        if (holds(caller, Role.ACCESS_ADMIN) || holds(caller, Role.SYSTEM_ADMIN)
                || holds(caller, Role.UNIVERSE_ADMIN) && reached.stream().anyMatch(caller::reaches)) {
            return view(g, reached);
        }
        if (memberships.groupsOf(actor).contains(g.getGroupId())) {
            return new GroupsApi.Group(String.valueOf(g.getGroupId()), g.getName(), null, null, null, null, null, null,
                    null, null, null);
        }
        throw GroupRejected.notFound();
    }

    // ===== 바꾸기 =====

    /** quring group 을 만든다 — Access Admin 만. */
    public GroupsApi.Group make(String actor, GroupsApi.GroupInput input) {
        requireAccessAdmin(actor);
        String name = name(input.name());
        String condition = condition(input.joinCondition());
        QuringGroup made = tx.execute(s -> groups.save(QuringGroup.builder().name(name)
                .source(GroupSource.QURING).joinCondition(condition).by(actor).at(now()).build()));
        changed(actor, made.getGroupId(), "create");
        return view(made, Set.of());
    }

    /**
     * quring group 을 구성원·닿는 Universe·좁히는 것과 함께 만든다. 하나라도 거절되면 아무것도 남지 않는다. 각 값은 만든 뒤 따로 바꿀
     * 때와 같은 문턱을 지난다 — null 이거나 빈 값은 주지 않은 것이라 그 문턱을 묻지 않는다.
     */
    public GroupsApi.Group make(String actor, GroupsApi.GroupInput input, List<String> memberIds,
                                List<Long> universeIds, GroupsApi.Restrictions narrowed) {
        return tx.execute(s -> {
            GroupsApi.Group made = make(actor, input);
            if (given(memberIds)) {
                made = members(actor, made.id(), new GroupsApi.MembersRequest(memberIds, null));
            }
            if (given(universeIds)) {
                made = universes(actor, made.id(), new GroupsApi.UniversesRequest(universeIds));
            }
            if (narrowed != null && (given(narrowed.toolsOff()) || given(narrowed.models())
                    || given(narrowed.toolsAsk()) || given(narrowed.serversOnly())
                    || given(narrowed.featuresOff()))) {
                made = restrictions(actor, made.id(), narrowed);
            }
            return made;
        });
    }

    /** 안에서 부른 쓰기를 한 변경으로 묶는다 — 하나라도 거절되면 바뀐 것도 감사 줄도 남지 않는다. */
    public GroupsApi.Group together(Supplier<GroupsApi.Group> writes) {
        return tx.execute(s -> writes.get());
    }

    private static boolean given(List<?> values) {
        return values != null && !values.isEmpty();
    }

    /** 이름과 가입 조건 — 없는 칸은 그대로다. IdP group 의 이름은 IdP 만 바꾼다. */
    public GroupsApi.Group change(String actor, String id, GroupsApi.GroupInput input) {
        Account caller = requireAccessAdmin(actor);
        QuringGroup g = require(id);
        if (!g.isQuring()) {
            throw idpOwned();
        }
        String name = input.name() == null ? null : name(input.name());
        String condition = input.joinCondition() == null ? null : condition(input.joinCondition());
        if (input.joinCondition() != null) {
            // 가입 조건은 Access Admin 자신을 구성원으로 들일 수 있다 — 그것이 자기에게 Universe 를 더하면 직접 넣는 것과 같다.
            requireConditionGivesSelfNothing(caller, g.getGroupId(), condition);
        }
        tx.executeWithoutResult(s -> {
            QuringGroup row = require(id);
            if (name != null) {
                row.rename(name, actor, now());
            }
            if (input.joinCondition() != null) {
                row.changeJoinCondition(condition, actor, now());
            }
            groups.save(row);
        });
        if (name != null) {
            changed(actor, g.getGroupId(), "rename");
        }
        if (input.joinCondition() != null) {
            changed(actor, g.getGroupId(), "join-condition");
        }
        return view(require(id), linksOf(g.getGroupId()));
    }

    /**
     * quring group 을 지운다 — 구성원·닿는 Universe·좁히는 것·Signup Code 에 실린 자리와 그 Group 이 나누던 memory·skill 이 함께
     * 사라진다. 줄은 지운 표시로 남아, 첫 기동이 같은 Universe 에 다시 만들지 않는다.
     */
    public void delete(String actor, String id) {
        requireAccessAdmin(actor);
        QuringGroup g = require(id);
        if (!g.isQuring()) {
            throw idpOwned();
        }
        tx.executeWithoutResult(s -> {
            QuringGroup row = require(id);
            row.markDeleted(actor, now());
            groups.save(row);
            members.deleteByGroupId(row.getGroupId());
            links.deleteByGroupId(row.getGroupId());
            limits.change(actor, row.getGroupId(), () -> restrictions.deleteByGroupId(row.getGroupId()));
            codeGroups.deleteByGroupId(row.getGroupId());
            deletions.orderedStream().forEach(d -> d.groupDeleted(row.getGroupId()));
        });
        changed(actor, g.getGroupId(), "delete");
    }

    /**
     * 직접 구성원을 더하고 뺀다 — Access Admin, 또는 그 Group 이 닿는 Universe 가 모두 자기 Universe 인 Universe Admin(자기는 빼고).
     */
    public GroupsApi.Group members(String actor, String id, GroupsApi.MembersRequest body) {
        Account caller = usable(actor);
        QuringGroup g = require(id);
        if (!g.isQuring()) {
            throw idpOwned();
        }
        // 찾은 계정의 id 로 판정하고 남긴다 — 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 도 그 계정을 찾는다.
        Map<String, Optional<String>> found = new LinkedHashMap<>();
        for (String user : clean(body.add())) {
            found.put(user, accounts.usable(user).map(Account::userId));
        }
        Set<String> add = new LinkedHashSet<>();
        found.values().forEach(account -> account.ifPresent(add::add));
        // 더 쓸 수 없는 계정도 구성원에서는 뺀다 — 찾지 못하면 적힌 id 그대로다.
        Set<String> remove = new LinkedHashSet<>();
        for (String user : clean(body.remove())) {
            remove.add(accounts.usable(user).map(Account::userId).orElse(user));
        }
        Set<Long> reached = linksOf(g.getGroupId());
        if (holds(caller, Role.ACCESS_ADMIN)) {
            if (add.contains(caller.userId())) {
                requireNoUniverseGained(caller, reached);
            }
        } else if (holds(caller, Role.UNIVERSE_ADMIN) && !reached.isEmpty()
                && reached.stream().allMatch(caller::reaches)) {
            if (add.contains(caller.userId()) || remove.contains(caller.userId())) {
                throw GroupRejected.forbidden("a Universe Admin does not change its own membership");
            }
        } else {
            throw refused(actor, "role:ACCESS_ADMIN",
                    "only an Access Admin, or a Universe Admin of every Universe the Group reaches, changes its members");
        }
        if (found.containsValue(Optional.<String>empty())) {
            throw new GroupRejected("account.notFound", 400, "a member named is not a usable account");
        }
        tx.executeWithoutResult(s -> {
            Set<String> listed = new TreeSet<>();
            members.findByGroupId(g.getGroupId()).stream().filter(m -> m.getSource() == MemberSource.DIRECT)
                    .forEach(m -> listed.add(m.getUserId()));
            // 다른 표기로 남아 있는 줄도 그 계정의 것이다.
            listed.addAll(accounts.known(List.copyOf(listed)).keySet());
            for (String user : add) {
                if (!listed.contains(user)) {
                    members.save(new QuringGroupMember(g.getGroupId(), user, MemberSource.DIRECT, actor, now()));
                }
            }
            for (String user : remove) {
                members.deleteOne(g.getGroupId(), user, MemberSource.DIRECT);
            }
        });
        changed(actor, g.getGroupId(), "members");
        return view(require(id), reached);
    }

    /** 닿는 Universe 를 통째로 바꾼다 — Access Admin(자기에게 Universe 를 더하지 않는 만큼)과 System Admin. */
    public GroupsApi.Group universes(String actor, String id, GroupsApi.UniversesRequest body) {
        Account caller = usable(actor);
        if (!holds(caller, Role.ACCESS_ADMIN) && !holds(caller, Role.SYSTEM_ADMIN)) {
            throw refused(actor, "role:SYSTEM_ADMIN", "only an Access Admin or a System Admin links Universes");
        }
        if (body.universeIds() == null) {
            throw GroupRejected.invalid("universeIds is required; send [] to unlink them all");
        }
        QuringGroup g = require(id);
        Set<Long> next = new TreeSet<>();
        for (Long u : body.universeIds()) {
            if (u == null) {
                throw GroupRejected.invalid("a Universe id is a number");
            }
            next.add(u);
        }
        // System Admin 을 함께 가져도 Access Admin 의 한도가 먼저다.
        if (holds(caller, Role.ACCESS_ADMIN) && memberships.groupsOf(actor).contains(g.getGroupId())) {
            requireNoUniverseGained(caller, next);
        }
        tx.executeWithoutResult(s -> {
            links.deleteByGroupId(g.getGroupId());
            next.forEach(u -> links.save(new QuringGroupUniverse(g.getGroupId(), u)));
        });
        changed(actor, g.getGroupId(), "universes");
        return view(require(id), next);
    }

    /** 좁히는 것을 통째로 바꾼다 — {@code quring.group-restriction.write} 를 가진 사람만(PID-I31). */
    public GroupsApi.Group restrictions(String actor, String id, GroupsApi.Restrictions body) {
        usable(actor);
        if (!permissions.admit(actor, GroupPermissions.GROUP_RESTRICTION_WRITE)) {
            throw GroupRejected.forbidden("changing what a Group narrows needs the Group restriction permission");
        }
        QuringGroup g = require(id);
        // 통째로 바꾸면 이 버전이 모르는 줄이 지워져, 그것이 좁히던 것이 열린다.
        if (restrictions.findByGroupId(g.getGroupId()).stream().anyMatch(r -> r.getKind() == RestrictionKind.UNREAD)) {
            throw GroupRejected.unread();
        }
        Map<RestrictionKind, Set<String>> next = new LinkedHashMap<>();
        next.put(RestrictionKind.TOOL_OFF, restrictionValues(body.toolsOff()));
        next.put(RestrictionKind.MODEL_ALLOWED, restrictionValues(body.models()));
        next.put(RestrictionKind.TOOL_ASK, restrictionValues(body.toolsAsk()));
        // 이 칸을 모르는 화면이 나머지 셋을 저장해도 닫아 둔 서버가 모두에게 열리지 않게.
        next.put(RestrictionKind.SERVER_ONLY, body.serversOnly() != null ? restrictionValues(body.serversOnly())
                : kept(g.getGroupId(), RestrictionKind.SERVER_ONLY));
        next.put(RestrictionKind.FEATURE_OFF, body.featuresOff() != null ? new TreeSet<>(features(body.featuresOff()))
                : kept(g.getGroupId(), RestrictionKind.FEATURE_OFF));
        limits.change(actor, g.getGroupId(), () -> {
            restrictions.deleteByGroupId(g.getGroupId());
            next.forEach((kind, values) -> values.forEach(v ->
                    restrictions.save(new QuringGroupRestriction(g.getGroupId(), kind, v))));
        });
        changed(actor, g.getGroupId(), "restrictions");
        return view(require(id), linksOf(g.getGroupId()));
    }

    private Set<String> kept(Long groupId, RestrictionKind kind) {
        return restrictions.findByGroupId(groupId).stream().filter(r -> r.getKind() == kind)
                .map(QuringGroupRestriction::getValue).collect(Collectors.toCollection(TreeSet::new));
    }

    /** 끌 기능의 이름 — 저장하는 꼴로. 카드가 서기 전에도 이것으로 거른다. */
    public static List<String> features(List<String> given) {
        return given.stream().map(v -> GroupFeature.of(v).orElseThrow(() -> GroupRejected.invalid("featuresOff names "
                + Arrays.stream(GroupFeature.values()).map(Enum::name).collect(Collectors.joining(", ")))).name())
                .distinct().sorted().toList();
    }

    // ===== 첫 기동 =====

    /** 첫 기동이 한 Universe 의 사람들로 quring group 하나를 만든다 — 부르는 쪽의 트랜잭션 안이다. */
    QuringGroup makeForUniverse(Long universeId, String name, String condition, Collection<String> people) {
        LocalDateTime at = now();
        String trimmed = name == null || name.isBlank() ? "Universe " + universeId : name.strip();
        QuringGroup made = groups.save(QuringGroup.builder()
                .name(trimmed.length() > MAX_NAME ? trimmed.substring(0, MAX_NAME) : trimmed)
                .source(GroupSource.QURING).madeForUniverseId(universeId)
                .joinCondition(condition == null || condition.isBlank() ? null : condition.strip())
                .by(GroupFirstStart.ACTOR).at(at).build());
        links.save(new QuringGroupUniverse(made.getGroupId(), universeId));
        for (String user : new TreeSet<>(people)) {
            members.save(new QuringGroupMember(made.getGroupId(), user, MemberSource.DIRECT, GroupFirstStart.ACTOR,
                    at));
        }
        return made;
    }

    boolean everMadeFor(Long universeId) {
        return groups.countByMadeForUniverseId(universeId) > 0;
    }

    // ===== 문턱 =====

    private Account usable(String actor) {
        return accounts.usable(actor).orElseThrow(() -> GroupRejected.forbidden("the account is not usable"));
    }

    private Account requireAccessAdmin(String actor) {
        Account caller = usable(actor);
        if (!holds(caller, Role.ACCESS_ADMIN)) {
            throw refused(actor, "role:ACCESS_ADMIN", "only an Access Admin makes, changes and deletes Groups");
        }
        return caller;
    }

    // 거절된 역할 문턱마다 Permission 한 줄 — 사람 관리의 문턱과 같다.
    private GroupRejected refused(String actor, String gate, String message) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.PERMISSION_REFUSED, gate, null,
                "NOT_HELD", null, null));
        return GroupRejected.forbidden(message);
    }

    // Access Admin 이 남에게 여는 데이터를 자기에게 여는 일 — 그 바꿈 뒤의 자기 Universe 가 지금보다 늘면 거절한다.
    private static void requireNoUniverseGained(Account caller, Collection<Long> reachedAfter) {
        for (Long u : reachedAfter) {
            if (!caller.reaches(u)) {
                throw GroupRejected.forbidden("an Access Admin does not give itself a Universe through a Group");
            }
        }
    }

    private void requireConditionGivesSelfNothing(Account caller, Long groupId, String condition) {
        if (condition == null || linksOf(groupId).stream().allMatch(caller::reaches)
                || memberships.groupsOf(caller.userId()).contains(groupId)) {
            return;
        }
        if (JoinCondition.isTrue(condition, memberships.attributesForJudging(caller.userId()))) {
            throw GroupRejected.forbidden("an Access Admin does not give itself a Universe through a Group");
        }
    }

    private static boolean holds(Account caller, Role role) {
        return caller.roles().contains(role);
    }

    // ===== 모양 =====

    private GroupsApi.Group view(QuringGroup g, Set<Long> reached) {
        List<String> listed = members.findByGroupId(g.getGroupId()).stream().filter(m -> g.counts(m.getSource()))
                .map(QuringGroupMember::getUserId).distinct().sorted().toList();
        Map<RestrictionKind, List<String>> byKind = new HashMap<>();
        for (QuringGroupRestriction r : restrictions.findByGroupId(g.getGroupId())) {
            byKind.computeIfAbsent(r.getKind(), k -> new ArrayList<>()).add(r.getValue());
        }
        byKind.values().forEach(list -> list.sort(String::compareTo));
        return new GroupsApi.Group(String.valueOf(g.getGroupId()), g.getName(), g.getSource().name(), g.getIdpKey(),
                List.copyOf(new TreeSet<>(reached)), g.getJoinCondition(), listed,
                new GroupsApi.Restrictions(byKind.getOrDefault(RestrictionKind.TOOL_OFF, List.of()),
                        byKind.getOrDefault(RestrictionKind.MODEL_ALLOWED, List.of()),
                        byKind.getOrDefault(RestrictionKind.TOOL_ASK, List.of()),
                        byKind.getOrDefault(RestrictionKind.SERVER_ONLY, List.of()),
                        byKind.getOrDefault(RestrictionKind.FEATURE_OFF, List.of())),
                g.getMadeForUniverseId(), g.getUpdatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(), g.getUpdatedBy());
    }

    private Map<Long, Set<Long>> linksByGroup() {
        Map<Long, Set<Long>> out = new HashMap<>();
        links.findAll().forEach(l -> out.computeIfAbsent(l.getGroupId(), k -> new TreeSet<>()).add(l.getUniverseId()));
        return out;
    }

    private Set<Long> linksOf(Long groupId) {
        Set<Long> out = new TreeSet<>();
        links.findByGroupId(groupId).forEach(l -> out.add(l.getUniverseId()));
        return out;
    }

    private QuringGroup require(String id) {
        try {
            return groups.findLive(Long.valueOf(id == null ? "" : id.strip())).orElseThrow(GroupRejected::notFound);
        } catch (NumberFormatException e) {
            throw GroupRejected.notFound();
        }
    }

    // ===== 검사 =====

    private static String name(String name) {
        if (name == null || name.isBlank()) {
            throw GroupRejected.invalid("name is required");
        }
        String clean = name.strip();
        if (clean.length() > MAX_NAME) {
            throw GroupRejected.invalid("name is at most " + MAX_NAME + " characters");
        }
        return clean;
    }

    /** null 이면 조건이 없다. */
    private static String condition(String condition) {
        if (condition == null || condition.isBlank()) {
            return null;
        }
        String clean = condition.strip();
        if (clean.length() > MAX_CONDITION) {
            throw GroupRejected.invalid("joinCondition is at most " + MAX_CONDITION + " characters");
        }
        String rejection = JoinCondition.rejectionOf(clean);
        if (rejection != null) {
            throw new GroupRejected("group.invalidJoinCondition", 400, rejection);
        }
        return clean;
    }

    private static Set<String> restrictionValues(List<String> values) {
        Set<String> out = new TreeSet<>();
        if (values == null) {
            return out;
        }
        for (String v : values) {
            if (v == null || v.isBlank() || v.strip().length() > MAX_RESTRICTION) {
                throw GroupRejected.invalid("a tool name or model id is 1 to " + MAX_RESTRICTION + " characters");
            }
            out.add(v.strip());
        }
        return out;
    }

    private static List<String> clean(List<String> ids) {
        if (ids == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String id : ids) {
            if (id == null || id.isBlank()) {
                throw GroupRejected.invalid("an account id is required");
            }
            out.add(id.strip());
        }
        return out;
    }

    private static GroupRejected idpOwned() {
        return new GroupRejected("group.idpOwned", 409, "an IdP group's name and members change only from the IdP");
    }

    private void changed(String actor, Long groupId, String kind) {
        AuditEntry entry = new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.GROUP_CHANGED,
                "group:" + groupId, null, kind, null, null);
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            tell(entry);
            return;
        }
        // 감사는 자기 트랜잭션으로 쓰여 바깥이 되돌려져도 남는다 — 커밋된 바꿈만 남기고 알린다.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                tell(entry);
            }
        });
    }

    private void tell(AuditEntry entry) {
        events.publishEvent(new GroupsChanged());
        audit.record(entry);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
