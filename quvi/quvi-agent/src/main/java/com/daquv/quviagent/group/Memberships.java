package com.daquv.quviagent.group;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


/**
 * 누가 어느 Group 의 구성원이고, 그래서 어느 Universe 에 닿고 무엇이 좁혀지는지 — 읽을 때마다 판정한다. 구성원 줄은 그 Group 의 출처가
 * 넣은 것만 세고(quring group 은 직접 넣은 것, IdP group 은 SCIM·클레임이 넣은 것), 가입 조건은 그 계정이 지닌 Request Attribute 로
 * 그때 판정한다 — 구성원으로 저장하지 않는다.
 *
 * <p>계약: 계정이 쓸 수 있는지는 보지 않는다(PID-I28 row 1) — 부르는 쪽이 이미 쓸 수 있는 계정만 넘기거나, 받은 목록을 거른다.
 */
@Service
public class Memberships {

    private final QuringGroupRepository groups;
    private final QuringGroupMemberRepository members;
    private final QuringGroupUniverseRepository links;
    private final QuringGroupRestrictionRepository restrictions;
    private final KeptAttributes attributes;

    Memberships(QuringGroupRepository groups, QuringGroupMemberRepository members,
                QuringGroupUniverseRepository links, QuringGroupRestrictionRepository restrictions,
                KeptAttributes attributes) {
        this.groups = groups;
        this.members = members;
        this.links = links;
        this.restrictions = restrictions;
        this.attributes = attributes;
    }

    /**
     * 한 턴이 좁혀지는 것 — 적용되는 Group 들의 것을 합친다.
     *
     * @param serversOff 다른 Group 이 자기 구성원에게만 연 MCP Server 의 등록 이름 — 이 사람은 그런 Group 의 구성원이 아니다
     * @param models 비었으면 목록을 둔 Group 이 없다(좁히지 않는다). 있으면 목록을 둔 Group 모두가 허락한 모델 id
     */
    public record Restrictions(Set<String> toolsOff, Optional<Set<String>> models, Set<String> toolsAsk,
                               Set<String> serversOff) {

        public static final Restrictions NONE = new Restrictions(Set.of(), Optional.empty(), Set.of(), Set.of());

        public Restrictions {
            toolsOff = Set.copyOf(toolsOff);
            models = models.map(Set::copyOf);
            toolsAsk = Set.copyOf(toolsAsk);
            serversOff = Set.copyOf(serversOff);
        }
    }

    /** 살아 있는 Group 과 그 Universe — 한 번 읽어 여러 판정에 쓴다. */
    private record Directory(Map<Long, QuringGroup> live, Map<Long, Set<Long>> universes) {

        Set<Long> universesOf(Collection<Long> groupIds) {
            Set<Long> out = new TreeSet<>();
            groupIds.forEach(id -> out.addAll(universes.getOrDefault(id, Set.of())));
            return out;
        }
    }

    private Directory directory() {
        Map<Long, QuringGroup> live = new LinkedHashMap<>();
        groups.findAllLive().forEach(g -> live.put(g.getGroupId(), g));
        Map<Long, Set<Long>> universes = new HashMap<>();
        for (QuringGroupUniverse l : links.findAll()) {
            if (live.containsKey(l.getGroupId())) {
                universes.computeIfAbsent(l.getGroupId(), k -> new TreeSet<>()).add(l.getUniverseId());
            }
        }
        return new Directory(live, universes);
    }

    // ===== 한 사람 =====

    /** 그 사람이 구성원인 살아 있는 Group 의 id — 이름 순. */
    @Transactional(readOnly = true)
    public List<Long> groupsOf(String userId) {
        return groupsOf(userId, directory());
    }

    private List<Long> groupsOf(String userId, Directory d) {
        return groupsOf(userId, d, null, false);
    }

    /**
     * @param held     그 사람이 지녔다고 칠 Request Attribute. null 이면 지금 지닌 것을 읽는다
     * @param mayCount 이 버전이 모르는 구성원 줄도 센다 — 좁히는 것을 읽을 때만
     */
    private List<Long> groupsOf(String userId, Directory d, Map<String, List<String>> held, boolean mayCount) {
        Set<Long> in = new LinkedHashSet<>();
        for (QuringGroupMember m : members.findByUserId(userId)) {
            QuringGroup g = d.live().get(m.getGroupId());
            if (g != null && (mayCount ? g.mayCount(m.getSource()) : g.counts(m.getSource()))) {
                in.add(g.getGroupId());
            }
        }
        for (QuringGroup g : d.live().values()) {
            if (in.contains(g.getGroupId()) || !hasJoinCondition(g)) {
                continue;
            }
            if (held == null) {
                held = attributes.forJudging(userId);
            }
            if (JoinCondition.isTrue(g.getJoinCondition(), held)) {
                in.add(g.getGroupId());
            }
        }
        return d.live().keySet().stream().filter(in::contains).toList();
    }

    /** 그 사람의 Universe — 구성원인 Group 이 닿는 Universe 모두, 작은 id 부터. */
    @Transactional(readOnly = true)
    public List<Long> universesOf(String userId) {
        Directory d = directory();
        return List.copyOf(d.universesOf(groupsOf(userId, d)));
    }

    /** 그 사람이 {@code held} 를 지닌다면 닿을 Universe — 속성을 바꾸기 전에 그 결과를 잰다. */
    @Transactional(readOnly = true)
    public List<Long> universesOf(String userId, Map<String, List<String>> held) {
        Directory d = directory();
        return List.copyOf(d.universesOf(groupsOf(userId, d, held, false)));
    }

    /**
     * 그 턴에 적용되는 Group — 그 사람의 Group 가운데 대화의 Universe 에 닿는 것과 어느 Universe 에도 닿지 않는 것.
     *
     * @param universeId 대화가 선 Universe. null 이면 대화가 어느 Universe 에도 서지 않았다 — 닿지 않는 Group 만 적용된다
     */
    @Transactional(readOnly = true)
    public List<Long> applying(String userId, Long universeId) {
        return applying(userId, universeId, false);
    }

    private List<Long> applying(String userId, Long universeId, boolean mayCount) {
        Directory d = directory();
        return groupsOf(userId, d, null, mayCount).stream().filter(id -> {
            Set<Long> reached = d.universes().getOrDefault(id, Set.of());
            return reached.isEmpty() || universeId != null && reached.contains(universeId);
        }).toList();
    }

    /** 적용되는 Group 의 제한을 합친다 — 끈 도구와 묻는 도구는 하나라도 정한 것 모두, 모델은 목록을 둔 Group 모두가 허락한 것. */
    @Transactional(readOnly = true)
    public Restrictions restrictions(String userId, Long universeId) {
        List<Long> applying = applying(userId, universeId, true);
        Closed closed = closed(userId);
        if (applying.isEmpty()) {
            return closed.servers().isEmpty() && closed.tools().isEmpty() ? Restrictions.NONE
                    : new Restrictions(closed.tools(), Optional.empty(), Set.of(), closed.servers());
        }
        Set<String> off = new TreeSet<>(closed.tools());
        Set<String> ask = new TreeSet<>();
        Map<Long, Set<String>> modelsByGroup = new HashMap<>();
        for (QuringGroupRestriction r : restrictions.findByGroupIds(applying)) {
            switch (r.getKind()) {
                case TOOL_OFF -> off.add(r.getValue());
                case TOOL_ASK -> ask.add(r.getValue());
                case MODEL_ALLOWED -> modelsByGroup.computeIfAbsent(r.getGroupId(), k -> new TreeSet<>())
                        .add(r.getValue());
                case SERVER_ONLY, FEATURE_OFF, UNREAD -> { }
            }
        }
        Set<String> models = null;
        for (Set<String> allowed : modelsByGroup.values()) {
            if (models == null) {
                models = new TreeSet<>(allowed);
            } else {
                models.retainAll(allowed);
            }
        }
        return new Restrictions(off, Optional.ofNullable(models), ask, closed.servers());
    }

    private static final Set<RestrictionKind> NOT_CLOSING = Set.of(RestrictionKind.TOOL_OFF,
            RestrictionKind.MODEL_ALLOWED, RestrictionKind.TOOL_ASK, RestrictionKind.FEATURE_OFF);

    private record Closed(Set<String> tools, Set<String> servers) {
    }

    // 대화의 Universe 를 보지 않는다 — 서버를 여는 것은 구성원이라는 것이지 그 대화에 적용되는 Group 이 아니다.
    private Closed closed(String userId) {
        Set<String> tools = featuresOff(userId).stream().flatMap(f -> f.tools().stream())
                .collect(Collectors.toCollection(TreeSet::new));
        List<QuringGroupRestriction> reserved = restrictions.findByKindNotIn(NOT_CLOSING);
        if (reserved.isEmpty()) {
            return new Closed(tools, Set.of());
        }
        Directory d = directory();
        List<Long> mine = groupsOf(userId, d);
        Set<String> off = new TreeSet<>();
        Set<String> open = new TreeSet<>();
        Set<String> unread = new TreeSet<>();
        for (QuringGroupRestriction r : reserved) {
            // 지운 Group 이 남긴 줄은 아무것도 닫지 않는다.
            if (!d.live().containsKey(r.getGroupId())) {
                continue;
            }
            if (r.getKind() == RestrictionKind.UNREAD) {
                unread.add(r.getValue());
            } else {
                (mine.contains(r.getGroupId()) ? open : off).add(r.getValue());
            }
        }
        off.removeAll(open);
        // 무엇을 누구에게 좁히는지 모른다 — 구성원에게도 닫는다.
        off.addAll(unread);
        tools.addAll(unread);
        return new Closed(tools, off);
    }

    // ===== 끈 기능 =====

    /**
     * 그 사람에게 꺼진 기능 — 구성원인 Group 하나라도 끈 것 모두. 방·마켓·공지는 대화 밖의 문이라 대화의 Universe 를 보지 않는다.
     */
    @Transactional(readOnly = true)
    public Set<GroupFeature> featuresOff(String userId) {
        Map<Long, Set<GroupFeature>> off = featuresOffByGroup();
        Set<GroupFeature> out = EnumSet.noneOf(GroupFeature.class);
        if (!off.isEmpty() && userId != null) {
            groupsOf(userId, directory(), null, true).forEach(id -> out.addAll(off.getOrDefault(id, Set.of())));
        }
        return out;
    }

    public boolean isOff(GroupFeature feature, String userId) {
        return featuresOff(userId).contains(feature);
    }

    /** 그 사람의 앱이 부르지 못하는 MCP Server 의 등록 이름 — 앱에도 닫는다고 정한 Group 이 없으면 비었다. */
    @Transactional(readOnly = true)
    public Set<String> serversOffInApps(String userId) {
        return isOff(GroupFeature.CLOSED_SERVERS_IN_APPS, userId) ? closed(userId).servers() : Set.of();
    }

    /** {@code candidates} 가운데 그 기능이 꺼진 사람. */
    @Transactional(readOnly = true)
    public Set<String> withFeatureOff(GroupFeature feature, Collection<String> candidates) {
        Set<Long> off = featuresOffByGroup().entrySet().stream().filter(e -> e.getValue().contains(feature))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        if (off.isEmpty()) {
            return Set.of();
        }
        return groupsOfMany(candidates, directory(), true).entrySet().stream()
                .filter(e -> e.getValue().stream().anyMatch(off::contains)).map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private Map<Long, Set<GroupFeature>> featuresOffByGroup() {
        Map<Long, Set<GroupFeature>> out = new HashMap<>();
        for (QuringGroupRestriction r : restrictions.findByKind(RestrictionKind.FEATURE_OFF)) {
            GroupFeature.of(r.getValue()).ifPresent(f -> out.computeIfAbsent(r.getGroupId(),
                    k -> EnumSet.noneOf(GroupFeature.class)).add(f));
        }
        return out;
    }

    // ===== 여러 사람 =====

    /** 그 Group 의 구성원 — 출처가 넣은 줄과 가입 조건을 채우는 계정. 계정이 쓸 수 있는지는 부르는 쪽이 거른다. */
    @Transactional(readOnly = true)
    public Set<String> membersOf(Long groupId, Collection<String> candidates) {
        Directory d = directory();
        QuringGroup g = d.live().get(groupId);
        if (g == null) {
            return Set.of();
        }
        Set<String> out = new TreeSet<>();
        for (QuringGroupMember m : members.findByGroupId(groupId)) {
            if (g.counts(m.getSource())) {
                out.add(m.getUserId());
            }
        }
        if (hasJoinCondition(g)) {
            attributes.forJudging(candidates).forEach((user, held) -> {
                if (JoinCondition.isTrue(g.getJoinCondition(), held)) {
                    out.add(user);
                }
            });
        }
        return out;
    }

    /** 한 사람이 구성원인 Group(이름 순)과 그 Group 들이 닿는 Universe(작은 id 부터). */
    public record Reach(List<Long> groupIds, List<Long> universeIds) {
    }

    /** 여러 사람의 {@link Reach} — 목록 화면이 한 번에 읽는다. */
    @Transactional(readOnly = true)
    public Map<String, Reach> reachOfMany(Collection<String> userIds) {
        Directory d = directory();
        Map<String, Reach> out = new LinkedHashMap<>();
        groupsOfMany(userIds, d, false).forEach((user, ids) -> out.put(user, new Reach(ids, List.copyOf(d.universesOf(ids)))));
        return out;
    }

    private Map<String, List<Long>> groupsOfMany(Collection<String> userIds, Directory d, boolean mayCount) {
        Map<String, Set<Long>> in = new HashMap<>();
        List<String> ids = new ArrayList<>(userIds);
        for (int from = 0; from < ids.size(); from += 500) {
            for (QuringGroupMember m : members.findByUserIds(ids.subList(from, Math.min(from + 500, ids.size())))) {
                QuringGroup g = d.live().get(m.getGroupId());
                if (g != null && (mayCount ? g.mayCount(m.getSource()) : g.counts(m.getSource()))) {
                    in.computeIfAbsent(m.getUserId(), k -> new LinkedHashSet<>()).add(g.getGroupId());
                }
            }
        }
        List<QuringGroup> conditioned = d.live().values().stream().filter(Memberships::hasJoinCondition).toList();
        if (!conditioned.isEmpty()) {
            attributes.forJudging(userIds).forEach((user, held) -> {
                for (QuringGroup g : conditioned) {
                    if (JoinCondition.isTrue(g.getJoinCondition(), held)) {
                        in.computeIfAbsent(user, k -> new LinkedHashSet<>()).add(g.getGroupId());
                    }
                }
            });
        }
        Map<String, List<Long>> out = new LinkedHashMap<>();
        for (String user : userIds) {
            Set<Long> mine = in.getOrDefault(user, Set.of());
            out.put(user, d.live().keySet().stream().filter(mine::contains).toList());
        }
        return out;
    }

    /** 그 Group 들이 닿는 Universe — 작은 id 부터. */
    @Transactional(readOnly = true)
    public List<Long> universesOfGroups(Collection<Long> groupIds) {
        return List.copyOf(directory().universesOf(groupIds));
    }

    Map<String, List<String>> attributesForJudging(String userId) {
        return attributes.forJudging(userId);
    }

    private static boolean hasJoinCondition(QuringGroup g) {
        return g.isQuring() && g.getJoinCondition() != null && !g.getJoinCondition().isBlank();
    }
}
