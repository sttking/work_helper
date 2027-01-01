package com.daquv.quviagent.group;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Accounts;

/**
 * IdP group 을 IdP 의 말대로 만들고 바꾸고 지우는 자리 — SCIM 과 IdP 로그인의 그룹 클레임만 부른다. IdP group 은 IdP 가 부르는 값
 * ({@code idp_key})으로 하나다: SCIM 이 민 것과 클레임이 말한 것이 같은 값이면 같은 Group 이다.
 *
 * <p>불변식: quring group 은 여기서 바뀌지 않는다. SCIM 은 SCIM 구성원 줄만, 클레임은 그 계정의 CLAIM 줄만 간다. 닿는 Universe·좁히는
 * 것은 quring 의 일이라 IdP 가 건드리지 않는다(지울 때 함께 사라질 뿐).
 */
@Service
public class IdpGroups {

    /** SCIM 이 만들고 바꾼 줄의 행위자. */
    public static final String SCIM = "scim";
    /** IdP 로그인의 클레임이 만든 Group·넣은 줄의 행위자. */
    static final String CLAIM = "idp";

    private static final int MAX_NAME = 255;
    private static final int MAX_CLAIMED = 500;

    /**
     * IdP group 하나 — {@code externalId} 는 SCIM 이 그것으로 불렀을 때만 있다(displayName 과 같아도). {@code members} 는 SCIM 이 넣은
     * 구성원, id 순.
     */
    public record Pushed(Long id, String name, String idpKey, String externalId, List<String> members,
                         LocalDateTime createdAt, LocalDateTime updatedAt) {
    }

    private final QuringGroupRepository groups;
    private final QuringGroupMemberRepository members;
    private final QuringGroupUniverseRepository links;
    private final QuringGroupRestrictionRepository restrictions;
    private final GroupLimits limits;
    private final QuringSignupCodeGroupRepository codeGroups;
    private final ObjectProvider<GroupDeletions> deletions;
    private final Accounts accounts;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;

    IdpGroups(QuringGroupRepository groups, QuringGroupMemberRepository members,
              QuringGroupUniverseRepository links, QuringGroupRestrictionRepository restrictions, GroupLimits limits,
              QuringSignupCodeGroupRepository codeGroups, ObjectProvider<GroupDeletions> deletions,
              Accounts accounts, PlatformTransactionManager txm, ApplicationEventPublisher events) {
        this.groups = groups;
        this.members = members;
        this.links = links;
        this.restrictions = restrictions;
        this.limits = limits;
        this.codeGroups = codeGroups;
        this.deletions = deletions;
        this.accounts = accounts;
        this.tx = new TransactionTemplate(txm);
        this.events = events;
    }

    // ===== 읽기 =====

    /** 살아 있는 IdP group — id 가 숫자가 아니거나 quring group 이면 비어 있다. */
    public Optional<Pushed> find(String id) {
        return parse(id).flatMap(groups::findLive).filter(QuringGroup::isIdp).map(this::pushed);
    }

    /** 그 id 가 살아 있는 quring group 인가 — SCIM 은 그것을 바꾸지 못한다. */
    public boolean isQuringGroup(String id) {
        return parse(id).flatMap(groups::findLive).map(QuringGroup::isQuring).orElse(false);
    }

    /** 살아 있는 IdP group 모두 — 이름 순. */
    public List<Pushed> all() {
        return groups.findLiveOf(GroupSource.IDP).stream().map(this::pushed).toList();
    }

    /** 그 계정이 SCIM·클레임으로 구성원인 살아 있는 IdP group. */
    public List<Pushed> of(String userId) {
        Set<Long> in = new LinkedHashSet<>();
        members.findByUserId(userId).stream().filter(m -> m.getSource() != MemberSource.DIRECT)
                .forEach(m -> in.add(m.getGroupId()));
        return groups.findLiveOf(GroupSource.IDP).stream().filter(g -> in.contains(g.getGroupId())).map(this::pushed)
                .toList();
    }

    // ===== SCIM =====

    /**
     * IdP group 하나를 만든다 — IdP 는 {@code externalId} 로, 없으면 {@code name} 으로 그것을 부른다. 같은 값으로 클레임이 먼저 만든 것이
     * 있으면 그것을 SCIM 의 것으로 삼는다.
     *
     * @param externalId null 이거나 비었으면 보내지 않은 것이다
     * @throws GroupRejected {@code group.idpKeyTaken}(409) — SCIM 이 이미 그 값으로 밀었다(가져간 클레임의 Group 도). {@code
     *                       account.notFound}(400) — 구성원이 계정이 아니다
     */
    public Pushed create(String name, String externalId, Collection<String> memberIds) {
        String cleanName = name(name);
        String external = external(externalId);
        String key = external != null ? external : cleanName;
        ScimKey scimKey = external != null ? ScimKey.EXTERNAL_ID : ScimKey.DISPLAY_NAME;
        Set<String> wanted = requireAccounts(memberIds);
        Long id = tx.execute(s -> {
            List<QuringGroup> same = groups.findLiveByIdpKey(GroupSource.IDP, key);
            QuringGroup g;
            if (same.isEmpty()) {
                g = groups.save(QuringGroup.builder().name(cleanName).source(GroupSource.IDP).idpKey(key)
                        .scimKey(scimKey).by(SCIM).at(now()).build());
            } else if (same.stream().anyMatch(x -> x.getScimKey() != null)) {
                throw new GroupRejected("group.idpKeyTaken", 409, "a Group the IdP pushed already has that name");
            } else {
                g = same.get(0);
                g.rename(cleanName, SCIM, now());
                g.pushedAs(key, scimKey, SCIM, now());
                groups.save(g);
            }
            replaceScimMembers(g.getGroupId(), wanted);
            return g.getGroupId();
        });
        events.publishEvent(new GroupsChanged());
        return find(String.valueOf(id)).orElseThrow();
    }

    /**
     * 이름·IdP 의 값·SCIM 구성원을 통째로 바꾼다 — {@link #create} 처럼 IdP 는 {@code externalId} 로, 없으면 {@code name} 으로 부른다.
     *
     * @throws GroupRejected {@code group.notFound}(404), {@code group.idpKeyTaken}(409), {@code account.notFound}(400)
     */
    public Pushed change(Long id, String name, String externalId, Collection<String> memberIds) {
        String cleanName = name(name);
        String external = external(externalId);
        String key = external != null ? external : cleanName;
        ScimKey scimKey = external != null ? ScimKey.EXTERNAL_ID : ScimKey.DISPLAY_NAME;
        Set<String> wanted = requireAccounts(memberIds);
        tx.executeWithoutResult(s -> {
            QuringGroup g = groups.findLive(id).filter(QuringGroup::isIdp).orElseThrow(GroupRejected::notFound);
            if (!key.equals(g.getIdpKey())) {
                if (groups.findLiveByIdpKey(GroupSource.IDP, key).stream()
                        .anyMatch(o -> !o.getGroupId().equals(g.getGroupId()))) {
                    throw new GroupRejected("group.idpKeyTaken", 409, "another IdP group already has that name");
                }
            }
            if (!key.equals(g.getIdpKey()) || scimKey != g.getScimKey()) {
                g.pushedAs(key, scimKey, SCIM, now());
            }
            if (!cleanName.equals(g.getName())) {
                g.rename(cleanName, SCIM, now());
            }
            groups.save(g);
            replaceScimMembers(g.getGroupId(), wanted);
        });
        events.publishEvent(new GroupsChanged());
        return find(String.valueOf(id)).orElseThrow();
    }

    /** IdP group 을 지운다 — 구성원·닿는 Universe·좁히는 것과 그 Group 이 나누던 memory·skill 이 함께 사라진다. */
    public void delete(Long id) {
        tx.executeWithoutResult(s -> {
            QuringGroup g = groups.findLive(id).filter(QuringGroup::isIdp).orElseThrow(GroupRejected::notFound);
            g.markDeleted(SCIM, now());
            groups.save(g);
            members.deleteByGroupId(id);
            links.deleteByGroupId(id);
            limits.change(SCIM, id, () -> restrictions.deleteByGroupId(id));
            codeGroups.deleteByGroupId(id);
            deletions.orderedStream().forEach(d -> d.groupDeleted(id));
        });
        events.publishEvent(new GroupsChanged());
    }

    // ===== IdP 로그인 =====

    /**
     * 그 계정의 클레임 구성원을 이번 로그인이 말한 Group 으로 정확히 간다 — 아직 없는 값은 그 이름의 IdP group 이 된다. 빈 목록이면 클레임
     * 구성원이 모두 걷힌다.
     */
    public void replaceClaimMemberships(String userId, Collection<String> keys) {
        Set<String> wanted = new LinkedHashSet<>();
        for (String k : keys) {
            if (k != null && !k.isBlank() && k.strip().length() <= MAX_NAME && wanted.size() < MAX_CLAIMED) {
                wanted.add(k.strip());
            }
        }
        boolean[] changed = new boolean[1];
        tx.executeWithoutResult(s -> {
            Set<Long> want = new TreeSet<>();
            for (String key : wanted) {
                List<QuringGroup> same = groups.findLiveByIdpKey(GroupSource.IDP, key);
                if (same.isEmpty()) {
                    same = List.of(groups.save(QuringGroup.builder().name(key).source(GroupSource.IDP).idpKey(key)
                            .by(CLAIM).at(now()).build()));
                    changed[0] = true;
                }
                // 같은 값의 Group 이 둘이면(첫 로그인 둘이 다퉜다) 먼저 만든 것이다.
                want.add(same.get(0).getGroupId());
            }
            Set<Long> held = new TreeSet<>();
            for (QuringGroupMember m : members.findByUserId(userId)) {
                if (m.getSource() == MemberSource.CLAIM) {
                    if (want.contains(m.getGroupId())) {
                        held.add(m.getGroupId());
                    } else {
                        members.deleteOne(m.getGroupId(), userId, MemberSource.CLAIM);
                        changed[0] = true;
                    }
                }
            }
            for (Long g : want) {
                if (!held.contains(g)) {
                    members.save(new QuringGroupMember(g, userId, MemberSource.CLAIM, CLAIM, now()));
                    changed[0] = true;
                }
            }
        });
        if (changed[0]) {
            events.publishEvent(new GroupsChanged());
        }
    }

    // ===== 도우미 =====

    private void replaceScimMembers(Long groupId, Set<String> wanted) {
        Set<String> held = new TreeSet<>();
        for (QuringGroupMember m : members.findByGroupId(groupId)) {
            if (m.getSource() == MemberSource.SCIM) {
                if (wanted.contains(m.getUserId())) {
                    held.add(m.getUserId());
                } else {
                    members.deleteOne(groupId, m.getUserId(), MemberSource.SCIM);
                }
            }
        }
        for (String user : wanted) {
            if (!held.contains(user)) {
                members.save(new QuringGroupMember(groupId, user, MemberSource.SCIM, SCIM, now()));
            }
        }
    }

    private Pushed pushed(QuringGroup g) {
        List<String> scim = members.findByGroupId(g.getGroupId()).stream()
                .filter(m -> m.getSource() == MemberSource.SCIM).map(QuringGroupMember::getUserId).sorted().toList();
        return new Pushed(g.getGroupId(), g.getName(), g.getIdpKey(),
                g.getScimKey() == ScimKey.EXTERNAL_ID ? g.getIdpKey() : null, scim, g.getCreatedAt(), g.getUpdatedAt());
    }

    private Set<String> requireAccounts(Collection<String> ids) {
        Set<String> out = new TreeSet<>();
        if (ids == null) {
            return out;
        }
        List<String> missing = new ArrayList<>();
        for (String id : ids) {
            if (id == null || !accounts.isLive(id.strip())) {
                missing.add(id);
            } else {
                out.add(id.strip());
            }
        }
        if (!missing.isEmpty()) {
            throw new GroupRejected("account.notFound", 400, "a member named is not an account");
        }
        return out;
    }

    private static String name(String name) {
        if (name == null || name.isBlank()) {
            throw GroupRejected.invalid("displayName is required");
        }
        String clean = name.strip();
        if (clean.length() > MAX_NAME) {
            throw GroupRejected.invalid("displayName is at most " + MAX_NAME + " characters");
        }
        return clean;
    }

    private static String external(String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return null;
        }
        String clean = externalId.strip();
        if (clean.length() > MAX_NAME) {
            throw GroupRejected.invalid("externalId is at most " + MAX_NAME + " characters");
        }
        return clean;
    }

    private static Optional<Long> parse(String id) {
        try {
            return id == null ? Optional.empty() : Optional.of(Long.valueOf(id.strip()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
