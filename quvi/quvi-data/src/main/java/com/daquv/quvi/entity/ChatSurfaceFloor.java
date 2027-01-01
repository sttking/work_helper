package com.daquv.quvi.entity;

import com.daquv.quvi.config.security.QuviRole;

import java.util.Set;

/**
 * 고객 화면의 한 자리를 누구부터 줄지. 값이 곧 하한선이고, 그 아래 사람에게 그 자리는
 * <b>존재하지 않는다</b> — 설정 목록에 꺼진 스위치로 남는 것이 아니라 줄이 없고, 딸린 기능도 꺼진다.
 *
 * <p><b>하한선은 값을 정하지 않는다.</b> 위에 선 사람에게는 그 줄이 보이고 켜고 끄는 것은 그
 * 사람이다 — 하한선이 정하는 것은 그 선택이 존재하는가까지다.
 *
 * <p>단계가 포함 관계라(아래 단계가 들이는 사람을 위 단계도 들인다) 고를 수 있는 것은 집합이 아니라 하한선 하나다. 선언
 * 순서가 좁은 것부터이고, 운영 설정 화면이 그 순서를 너비로 읽는다.
 *
 * <p>계약: 저장된 값이 null 이거나 아는 이름이 아니면 호출자가 준 기본값이다. 모르는 값을 "전원"
 * 으로 읽으면 이름이 바뀐 배포에서 안 보이던 것이 조용히 열리므로, 기본값은 좁은 쪽에서 고른다.
 */
public enum ChatSurfaceFloor {

    NONE,
    SYSTEM_ADMIN,
    /** System Admin 도 Universe Admin 의 일을 한다. */
    UNIVERSE_ADMIN,
    ANY_ROLE,
    /** 역할 없는 사람까지. */
    EVERYONE;

    public boolean admits(Set<QuviRole> roles) {
        return switch (this) {
            case NONE -> false;
            case SYSTEM_ADMIN -> roles.contains(QuviRole.SYSTEM_ADMIN);
            case UNIVERSE_ADMIN -> roles.contains(QuviRole.SYSTEM_ADMIN) || roles.contains(QuviRole.UNIVERSE_ADMIN);
            case ANY_ROLE -> !roles.isEmpty();
            case EVERYONE -> true;
        };
    }

    /**
     * 계약: {@code fallback} 은 <b>이 축이 생기기 전의 화면을 그대로 재현하는 값</b>이다. 자리마다
     * 다르므로 호출자가 준다 — 여기에 하나를 정해 두면 업그레이드만으로 어느 배포의 화면이 바뀐다.
     */
    public static ChatSurfaceFloor of(String stored, ChatSurfaceFloor fallback) {
        if (stored == null) {
            return fallback;
        }
        for (ChatSurfaceFloor floor : values()) {
            if (floor.name().equalsIgnoreCase(stored.trim())) {
                return floor;
            }
        }
        return fallback;
    }
}
