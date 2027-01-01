package com.daquv.quviagent.settings;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Role;

/**
 * 대화 화면의 한 자리를 누구부터 줄지 — quvi-data 의 {@code ChatSurfaceFloor} 와 같은 단계·같은 순서(좁은 것부터)다. 아래 단계가
 * 들이는 사람을 위 단계도 들이므로 고르는 것은 집합이 아니라 하한선 하나다.
 */
public enum ChatUiFloor {

    NONE,
    SYSTEM_ADMIN,
    /** System Admin 도 Universe Admin 의 일을 한다. */
    UNIVERSE_ADMIN,
    /** 내장 역할이나 Custom Role 중 하나라도 가진 사람. */
    ANY_ROLE,
    /** 역할 없는 사람까지. */
    EVERYONE;

    public boolean admits(Account account) {
        Set<Role> roles = account.roles();
        return switch (this) {
            case NONE -> false;
            case SYSTEM_ADMIN -> roles.contains(Role.SYSTEM_ADMIN);
            case UNIVERSE_ADMIN -> roles.contains(Role.SYSTEM_ADMIN) || roles.contains(Role.UNIVERSE_ADMIN);
            case ANY_ROLE -> !roles.isEmpty() || !account.customRoleIds().isEmpty();
            case EVERYONE -> true;
        };
    }

    /** 고를 수 있는 값을 좁은 것부터 — 화면이 이 순서로 보인다. */
    public static List<String> names() {
        return List.of(values()).stream().map(Enum::name).toList();
    }

    /** 계약: 비었으면 {@code fallback}(null 일 수 있다). 모르는 이름은 {@link #NONE} — 더 새 버전이 저장한 것이면 넓게 열지 않는다. */
    public static ChatUiFloor stored(String stored, ChatUiFloor fallback) {
        return stored == null || stored.isBlank() ? fallback : of(stored, NONE);
    }

    /** 계약: 비었거나 모르는 이름이면 {@code fallback}(null 일 수 있다). */
    public static ChatUiFloor of(String stored, ChatUiFloor fallback) {
        if (stored == null) {
            return fallback;
        }
        String wanted = stored.strip().toUpperCase(Locale.ROOT);
        for (ChatUiFloor floor : values()) {
            if (floor.name().equals(wanted)) {
                return floor;
            }
        }
        return fallback;
    }
}
