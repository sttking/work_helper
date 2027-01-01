package com.daquv.quvi.service.context;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionQueryService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — 행위자가 없는 실행이 컨텍스트 좌표를 안 넘기면 <b>멈추고</b>, 그 사실이 그대로
 * 말해진다.
 *
 * <p>지키는 주장 둘:
 * <ul>
 *   <li>배포 기본 범위로 조용히 접지 않는다 — 행위자가 없다는 것은 "기본값으로 하라" 가 아니라 어느
 *       범위인지 아무도 안 정했다는 뜻이고, 범위가 여럿인 배포에서 그 기본값은 남의 범위다.</li>
 *   <li>실패가 <b>인증 문제로 말해지지 않는다</b> — 아무것도 인증하지 않는 자리에서 "인증이 필요합니다"
 *       가 찍히면 원인이 토큰·session 으로 읽히고, 진짜 원인(호출자가 version 을 안 넘겼다)은 로그 어디에도
 *       안 남는다.</li>
 * </ul>
 *
 * Rule: CTX-C12, SV-C1, SV-I2
 */
class ContextVersionResolverHeadlessTest {

    private final SettingService settingService = mock(SettingService.class);
    private final SlVersionQueryService queryService = mock(SlVersionQueryService.class);

    private final ContextVersionResolver resolver =
            new ContextVersionResolver(settingService, queryService);

    @BeforeEach
    @AfterEach
    void noActor() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("행위자 없는 실행이 version 을 안 넘기면 배포 기본 범위로 접지 않고 멈춘다")
    void aHeadlessCallWithoutAVersionDoesNotFallBackToTheDeploymentDefault() {
        assertThatThrownBy(() -> resolver.resolve(null))
                .isInstanceOf(BusinessException.class);

        verify(settingService, never()).universeIdOf(any());
    }

    @Test
    @DisplayName("그 실패는 인증 문제로 말해지지 않는다")
    void andItDoesNotCallItselfAnAuthenticationProblem() {
        assertThatThrownBy(() -> resolver.resolve(null))
                .hasMessageContaining("Universe")
                .hasMessageContaining("versionId")
                .as("여기는 아무것도 인증하지 않는 자리다")
                .hasMessageNotContaining("인증");
    }
}
