package com.daquv.quvi.service.audit;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.service.SettingService;

import lombok.RequiredArgsConstructor;

/**
 * Audit Log 을 누가 읽고 어느 줄까지 읽는가 — 화면의 목록과 파일 내려받기가 이 한 판정을 쓴다. 둘이 따로 재면 한쪽이 넓어진 날 그
 * 쪽이 다른 Universe 의 기록을 내준다. 요청 thread 에서 부른다: 신원과 역할을 {@link AuthContext} 에서 읽는다.
 */
@Component
@RequiredArgsConstructor
public class AuditLogReadScope {

    // 읽을 수 있는 사람은 조작할 수 있는 사람과 같은 역할이다 — 운영자와 함께, 읽기만 하는 Auditor 와 역할을 주고 거둔 기록을 봐야
    // 하는 Access Admin. 더 넓게 열면 이 표가 곧 조작 표면의 목록이 된다.
    public static final Set<QuviRole> READERS = Collections.unmodifiableSet(EnumSet.of(QuviRole.UNIVERSE_ADMIN,
            QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR, QuviRole.ACCESS_ADMIN));

    private final SettingService settingService;

    public static boolean isReader() {
        return AuthContext.hasAnyRole(READERS);
    }

    /** 읽는 사람의 범위로 좁힌 조건 — 읽는 역할이 없으면 NOT_AUTHORIZED 로 거절한다. */
    public AuditLogCondition narrow(AuditLogCondition condition) {
        AuthContext.requireAnyRole(READERS.toArray(QuviRole[]::new));
        // 배포 전체를 다루는 사람과 Auditor 는 전부 본다. Universe Admin 은 자기 Universe 안의 운영만 하므로 거기 사람의 줄만 —
        // 넓히면 다른 Universe 에서 누가 무엇을 했는지(막힌 로그인까지)가 이 표에서 읽힌다.
        if (AuthContext.isDeploymentWide() || AuthContext.hasRole(QuviRole.AUDITOR)) {
            return condition;
        }
        Long universeId = settingService.universeIdOf(AuthContext.getCurrentUserId());
        return condition.within(new AuditLogCondition.UniverseScope(universeId,
                universeId != null && universeId.equals(settingService.deploymentDefaultUniverseId())));
    }
}
