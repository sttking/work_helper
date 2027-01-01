package com.daquv.quviagent.apps;

import java.io.IOException;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

import com.daquv.quviagent.account.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 앱의 보임 조건({@code needs}) — 없거나 null 이면 모두, {@code {"anyRole":[내장 역할 이름…]}} 이면 그 가운데 하나라도 지금 가진
 * 사람이다. 그 밖의 꼴과 모르는 역할 이름은 아무에게도 보이지 않는다. 목록과 시작 질문이 이 판정 하나를 쓴다.
 */
final class AppNeeds {

    static final String ANY_ROLE = "anyRole";

    private static final AppNeeds EVERYONE = new AppNeeds(null);
    private static final AppNeeds NOBODY = new AppNeeds(Set.of());

    // null: 모두. 비어 있으면 아무도.
    private final Set<Role> anyRole;

    private AppNeeds(Set<Role> anyRole) {
        this.anyRole = anyRole;
    }

    /** 저장된 글자({@code null} 이면 조건 없음)를 읽는다 — 읽지 못하는 글자는 아무에게도 보이지 않는다. */
    static AppNeeds parse(ObjectMapper json, String needs) {
        if (needs == null) {
            return EVERYONE;
        }
        try {
            return of(json.readTree(needs));
        } catch (IOException e) {
            return NOBODY;
        }
    }

    // 뒤 릴리스가 더할 조건(다른 키)이나 역할을 이 서버가 모른다고 넓게 읽으면 그 앱이 뜻하지 않은 사람에게 보인다 — 좁게 읽는다.
    static AppNeeds of(JsonNode needs) {
        if (needs == null || needs.isNull()) {
            return EVERYONE;
        }
        JsonNode names = needs.path(ANY_ROLE);
        if (!needs.isObject() || needs.size() != 1 || !names.isArray() || names.isEmpty()) {
            return NOBODY;
        }
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (JsonNode name : names) {
            Role role = known(name);
            if (role == null) {
                return NOBODY;
            }
            roles.add(role);
        }
        return new AppNeeds(Set.copyOf(roles));
    }

    boolean everyone() {
        return anyRole == null;
    }

    /** @param held 그 사람이 지금 가진 내장 역할 — {@link #everyone()} 이면 읽지 않으므로 null 이어도 된다 */
    boolean admits(Collection<Role> held) {
        return anyRole == null || (held != null && held.stream().anyMatch(anyRole::contains));
    }

    // 이름은 적힌 그대로 맞춘다 — 대소문자를 너그럽게 받으면 quring-web 이 제품 앱에서 거절하는 이름을 여기서는 받는다.
    private static Role known(JsonNode name) {
        if (!name.isTextual()) {
            return null;
        }
        for (Role role : Role.values()) {
            if (role.known() && role.name().equals(name.asText())) {
                return role;
            }
        }
        return null;
    }
}
