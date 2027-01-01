package com.daquv.quviagent.group;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

/**
 * Signup Code 가 싣는 quring group — 코드를 만들 때 정하고, 그 코드로 선 계정은 그 Group 의 직접 구성원이 된다(PID-I8). 코드 자체는
 * quvi-data 의 표에 있고, 실은 Group 은 quring 의 표에 따로 있다.
 *
 * <p>계약: {@link #carry}·{@link #admit} 은 부르는 쪽의 트랜잭션 안에서 쓴다 — 코드·계정과 같은 걸음에 선다.
 */
@Service
public class SignupCodeGroups {

    private final QuringSignupCodeGroupRepository rows;
    private final QuringGroupRepository groups;
    private final QuringGroupMemberRepository members;
    private final Memberships memberships;

    SignupCodeGroups(QuringSignupCodeGroupRepository rows, QuringGroupRepository groups,
                     QuringGroupMemberRepository members, Memberships memberships) {
        this.rows = rows;
        this.groups = groups;
        this.members = members;
        this.memberships = memberships;
    }

    /**
     * 코드가 실을 Group 의 id — 모두 살아 있는 quring group 이어야 한다(PID-I24 row 4a).
     *
     * @throws GroupRejected 없는 Group 이거나 IdP group 일 때
     */
    public List<Long> requireQuringGroups(List<String> ids) {
        Set<Long> out = new LinkedHashSet<>();
        if (ids == null) {
            return List.of();
        }
        for (String id : ids) {
            Long key;
            try {
                key = Long.valueOf(id == null ? "" : id.strip());
            } catch (NumberFormatException e) {
                throw GroupRejected.notFound();
            }
            QuringGroup g = groups.findLive(key).orElseThrow(GroupRejected::notFound);
            if (!g.isQuring()) {
                throw new GroupRejected("signupCode.idpGroup", 400,
                        "a Signup Code carries Groups made here only; an IdP group's members come from the IdP");
            }
            out.add(key);
        }
        return List.copyOf(out);
    }

    /** 그 Group 들이 닿는 Universe — 작은 id 부터. */
    public List<Long> universesOf(Collection<Long> groupIds) {
        return groupIds.isEmpty() ? List.of() : memberships.universesOfGroups(groupIds);
    }

    public void carry(Long signupCodeId, Collection<Long> groupIds) {
        groupIds.forEach(g -> rows.save(new QuringSignupCodeGroup(signupCodeId, g)));
    }

    /** 코드마다 실은 Group 의 id — 지운 Group 은 빠진다. */
    public Map<Long, List<Long>> groupsOf(Collection<Long> signupCodeIds) {
        Map<Long, List<Long>> out = new LinkedHashMap<>();
        if (signupCodeIds.isEmpty()) {
            return out;
        }
        List<Long> ids = new ArrayList<>(signupCodeIds);
        for (int from = 0; from < ids.size(); from += 500) {
            for (QuringSignupCodeGroup r : rows.findBySignupCodeIds(ids.subList(from, Math.min(from + 500,
                    ids.size())))) {
                out.computeIfAbsent(r.getSignupCodeId(), k -> new ArrayList<>()).add(r.getGroupId());
            }
        }
        return out;
    }

    /** 코드로 선 계정을 그 코드가 실은 살아 있는 quring group 의 직접 구성원으로 넣는다. */
    public void admit(Long signupCodeId, String userId, String by) {
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        for (QuringSignupCodeGroup r : rows.findBySignupCodeId(signupCodeId)) {
            groups.findLive(r.getGroupId()).filter(QuringGroup::isQuring).ifPresent(g ->
                    members.save(new QuringGroupMember(g.getGroupId(), userId, MemberSource.DIRECT, by, at)));
        }
    }
}
