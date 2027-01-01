package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 내장 역할 — quvi-data 의 역할 코드와 같은 이름이다(토큰 클레임 {@code roles} 의 값이 이 이름이고 quvi-data 가 그대로 읽는다).
 * 배포 전체 역할(System Admin·Access Admin)은 IdP 역할 매핑과 Signup Code 로 받지 못한다.
 */
public enum Role {
    SYSTEM_ADMIN(true),
    ACCESS_ADMIN(true),
    UNIVERSE_ADMIN(false),
    SL_EDITOR(false),
    SL_APPROVER(false),
    SL_MAINTAINER(false),
    AUDITOR(false),
    /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 아무것도 주지 않는다. 배포 전체 역할일 수 있으므로 그 계정을 다루는 것은 그만큼 막는다. */
    UNREAD(true);

    /** 낮은 단계부터. */
    private static final List<Role> SL_LADDER = List.of(SL_EDITOR, SL_APPROVER, SL_MAINTAINER);

    private final boolean deploymentWide;

    Role(boolean deploymentWide) {
        this.deploymentWide = deploymentWide;
    }

    public boolean known() {
        return this != UNREAD;
    }

    public boolean deploymentWide() {
        return deploymentWide;
    }

    /** 가진 역할에 그 사다리 아래 단계를 더한 집합 — quvi-data 의 판정과 같다. 화면에 보이고 토큰에 싣는 것은 가진 그대로다. */
    static Set<Role> expand(Collection<Role> held) {
        Set<Role> out = EnumSet.noneOf(Role.class);
        for (Role role : held) {
            out.add(role);
            out.addAll(SL_LADDER.subList(0, SL_LADDER.indexOf(role) + 1));
        }
        return out;
    }

    public static Optional<Role> parse(String name) {
        if (name == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(name.strip().toUpperCase(Locale.ROOT))).filter(Role::known);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
