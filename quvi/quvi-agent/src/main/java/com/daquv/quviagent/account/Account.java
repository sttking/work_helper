package com.daquv.quviagent.account;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 토큰을 찍는 순간의 계정 — 쓸 수 있는 계정만 이 모양이 된다. 역할·Custom Role·Universe·지닌 Request Attribute 는 그 순간의 값이고,
 * 토큰은 이것을 클레임으로 싣는다.
 *
 * @param customRoleIds 가진 Custom Role 의 id — 이름은 바뀔 수 있어 id 를 싣는다
 * @param universeId    기본 Universe — 고른 것이 아직 그 사람의 것이면 그것, 아니면 가장 작은 id, 없으면 null
 * @param universeIds   그 사람의 Universe — 구성원인 Group 이 닿는 Universe 모두, 작은 id 부터
 * @param attributes    토큰의 최상위 클레임으로 실을 Request Attribute — 이름 → 글 또는 글의 목록
 */
public record Account(String userId, String name, Set<Role> roles, List<Long> customRoleIds, Long universeId,
                      List<Long> universeIds, Map<String, Object> attributes) {

    public Account {
        roles = Set.copyOf(roles);
        customRoleIds = List.copyOf(customRoleIds);
        universeIds = List.copyOf(universeIds);
        attributes = Map.copyOf(attributes);
    }

    /** 그 Universe 하나에만 닿고 지닌 Request Attribute 가 없는 계정. */
    public Account(String userId, String name, Set<Role> roles, List<Long> customRoleIds, Long universeId) {
        this(userId, name, roles, customRoleIds, universeId, universeId == null ? List.of() : List.of(universeId),
                Map.of());
    }

    /** 그 사람이 닿는 Universe 인가. */
    public boolean reaches(Long universe) {
        return universe != null && universeIds.contains(universe);
    }
}
