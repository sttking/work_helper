package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.config.security.QuviRole;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

/**
 * 관리 화면 묶음 — SQL 결과가 보이는 채팅 밖 출구를, 그곳을 여는 역할 집합으로 묶은 것. Masking Exception 의 행이다.
 *
 * <p>역할 집합은 그 화면들의 문(SecurityConfig·ConsoleGate)과 같아야 한다. 문이 바뀌면 여기도 바뀐다 — 열 수 없는 역할에
 * 예외를 두면 그 칸은 아무것도 하지 않은 채 저장된다.
 */
public enum AdminScreenGroup {

    CONSOLE(EnumSet.of(QuviRole.SYSTEM_ADMIN, QuviRole.UNIVERSE_ADMIN,
            QuviRole.SL_MAINTAINER, QuviRole.SL_APPROVER, QuviRole.SL_EDITOR, QuviRole.AUDITOR)),
    CODE_MAPPING_COLLECTION(EnumSet.of(QuviRole.SL_MAINTAINER));

    private final Set<QuviRole> openedBy;

    AdminScreenGroup(Set<QuviRole> openedBy) {
        this.openedBy = openedBy;
    }

    public Set<QuviRole> openedBy() {
        return EnumSet.copyOf(openedBy);
    }

    public boolean opens(QuviRole role) {
        return openedBy.contains(role);
    }

    /** {@code roles} 중 이 묶음을 여는 것 — 펼친 역할을 받는다(Semantic Layer 사다리). */
    Set<QuviRole> openersAmong(Collection<QuviRole> roles) {
        Set<QuviRole> out = EnumSet.noneOf(QuviRole.class);
        if (roles != null) {
            for (QuviRole role : roles) {
                if (openedBy.contains(role)) out.add(role);
            }
        }
        return out;
    }
}
