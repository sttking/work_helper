package com.daquv.quvi.config.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 사람에게 붙는 역할. 관리 역할(System Admin·Access Admin·Universe Admin·Auditor)은 여럿을 가지며 사이에 위아래가
 * 없다 — Access Admin 이 System Admin 을 겸하지 않는다. 겸하려면 둘 다 받는다.
 *
 * <p>Semantic Layer 역할은 사다리다(Editor &lt; Approver &lt; Maintainer) — 한 사람이 그중 하나만 받고, 위 단계는 아래
 * 단계의 일을 모두 한다. 판정은 늘 {@link #expand} 로 펼친 집합을 본다.
 */
public enum QuviRole {

    /** Universe 조립·해체, DB Source, API key, 배포 설정. */
    SYSTEM_ADMIN(true),
    /** 사람을 만들고 지우고, 역할을 주고 거둔다. 그 밖의 일은 못 한다. */
    ACCESS_ADMIN(true),
    /** 자기 Universe 안의 운영 — 파이프라인·테스트·지식·배정·Signup Code. System Admin 도 이 일을 한다. */
    UNIVERSE_ADMIN(false),
    /** Semantic Layer 를 branch 에서 고치고 PR 을 연다. */
    SL_EDITOR(false),
    /** Editor 가 하는 일에 더해, 남이 연 PR 을 승인하고 merge·revert 한다. 자기 PR 은 다른 Approver·Maintainer 가 들인다. */
    SL_APPROVER(false),
    /** Approver 가 하는 일에 더해, 자기 PR 을 승인 없이 main 에 들인다. */
    SL_MAINTAINER(false),
    /** 이력·diff·승인 기록·Audit Log 를 읽기만 한다. */
    AUDITOR(false);

    /** 낮은 단계부터. */
    public static final List<QuviRole> SL_LADDER = List.of(SL_EDITOR, SL_APPROVER, SL_MAINTAINER);

    /**
     * 한 Universe 의 운영·Semantic Layer 일을 하는 사람 — 상태를 바꾸는 운영 손잡이(테스트 실행, Suggestion 판정, Issue 처리,
     * Column Label 편집)가 연다. {@code SL_EDITOR} 는 펼친 역할이라 세 단계를 다 뜻한다. Version 정의 쓰기는 이것과 따로
     * Editor 를 요구한다(VersionWriteGuard).
     */
    public static final Set<QuviRole> CURATORS = Collections.unmodifiableSet(
            EnumSet.of(SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR));

    /** {@link #CURATORS} 에 더해 그 일의 기록을 읽고 말(댓글·Question·Suggestion)만 남기는 Auditor. */
    public static final Set<QuviRole> CURATION_READERS = Collections.unmodifiableSet(
            EnumSet.of(SYSTEM_ADMIN, UNIVERSE_ADMIN, SL_EDITOR, AUDITOR));

    private final boolean deploymentWide;

    QuviRole(boolean deploymentWide) {
        this.deploymentWide = deploymentWide;
    }

    public boolean isSlLevel() {
        return SL_LADDER.contains(this);
    }

    /**
     * 저장된 역할에 그 사다리 아래 단계를 더한 집합 — 판정이 보는 것. 화면에 보이고 내보내는 것은 저장된 그대로다.
     *
     * <p>함정: 판정하는 자리에서 이것을 건너뛰고 저장된 행을 직접 보면 Maintainer 가 Editor 의 일에서 막힌다.
     */
    public static Set<QuviRole> expand(Collection<QuviRole> held) {
        Set<QuviRole> out = EnumSet.noneOf(QuviRole.class);
        out.addAll(held);
        highestSlLevel(held).ifPresent(top -> out.addAll(SL_LADDER.subList(0, SL_LADDER.indexOf(top) + 1)));
        return out;
    }

    /** 두 출처(운영자·IdP)가 다른 단계를 세웠으면 높은 쪽이다. */
    public static Optional<QuviRole> highestSlLevel(Collection<QuviRole> held) {
        for (int i = SL_LADDER.size() - 1; i >= 0; i--) {
            if (held.contains(SL_LADDER.get(i))) {
                return Optional.of(SL_LADDER.get(i));
            }
        }
        return Optional.empty();
    }

    /** 이 역할 바로 아래 단계들 — 사다리 밖의 역할은 빈 목록. */
    public List<QuviRole> implied() {
        return isSlLevel() ? SL_LADDER.subList(0, SL_LADDER.indexOf(this)) : List.of();
    }

    /** 사람에게 보이는 역할 이름 — 제품 어휘라 번역하지 않는다. */
    public String label() {
        return switch (this) {
            case SYSTEM_ADMIN -> "System Admin";
            case ACCESS_ADMIN -> "Access Admin";
            case UNIVERSE_ADMIN -> "Universe Admin";
            case SL_EDITOR -> "Semantic Layer Editor";
            case SL_APPROVER -> "Semantic Layer Approver";
            case SL_MAINTAINER -> "Semantic Layer Maintainer";
            case AUDITOR -> "Auditor";
        };
    }

    /**
     * 그 일을 하는 역할을 사람에게 말할 때의 이름 — {@code roles} 는 판정이 받는 집합이다. 사다리는 가장 낮은 단계 하나로 적는다:
     * 위 단계는 아래 단계의 일을 함께 한다.
     */
    public static String labelsOf(Collection<QuviRole> roles) {
        List<String> out = new ArrayList<>();
        boolean slWritten = false;
        for (QuviRole role : values()) {
            if (!roles.contains(role) || role.isSlLevel() && slWritten) {
                continue;
            }
            slWritten |= role.isSlLevel();
            out.add(role.isSlLevel() && role != SL_MAINTAINER ? role.label() + " or above" : role.label());
        }
        return String.join(", ", out);
    }

    /** 배포 전체에 걸리는 역할인가 — Universe 하나 안에서 끝나지 않는다. */
    public boolean isDeploymentWide() {
        return deploymentWide;
    }

    /**
     * IdP 매핑으로 줄 수 있는가. 배포 전체 역할은 아니다 — 그것을 열면 IdP 그룹을 고칠 수 있는
     * 사람이 이 배포의 관리자를 늘린다(ADR 0165 가 막은 이유가 그 둘에만 남는다).
     */
    public boolean isIdpGrantable() {
        return !deploymentWide;
    }

    public static Optional<QuviRole> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(value.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Spring Security 권한 이름 — 역할마다 {@code ROLE_<역할>} 에 더해 둘을 싣는다. {@code SIGNED_IN} 은 로그인한
     * 사람 모두, {@code CONSOLE} 은 역할이 하나라도 있는 사람이다(운영 화면에 들어오는 문).
     *
     * <p>함정: {@code roles} 는 {@link #expand} 로 펼친 것이어야 한다 — 매처는 {@code SL_EDITOR} 하나로 Semantic Layer
     * 역할 전부를 연다. 관리 역할에는 위계가 없어(RoleHierarchy 없음) Universe Admin 의 일을 여는 매처는 System Admin 도
     * 함께 적는다.
     */
    public static List<String> authorityNamesOf(Collection<QuviRole> roles) {
        List<String> names = new ArrayList<>();
        names.add("ROLE_SIGNED_IN");
        if (!roles.isEmpty()) {
            names.add("ROLE_CONSOLE");
        }
        for (QuviRole role : roles) {
            names.add("ROLE_" + role.name());
        }
        return names;
    }
}
