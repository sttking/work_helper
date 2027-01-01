package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>기동 때 배포 설정으로 푼 2차 인증 줄은 허용 줄이라 Reason 이 비고, 그 설정 이름은 요청 요약에 든다.</b>
 *
 * <p>Audit Log 의 Reason 은 "왜 막혔나" 다 — 허용 줄에 값이 있으면 화면에서 성공이 거절 사유를 단 것처럼 읽힌다.
 * 남긴 줄 자체가 이 경로의 관측 가능한 결과라 기록 인자를 잡아 본다.
 */
@ExtendWith(MockitoExtension.class)
class SecondFactorStartupResetAuditLineTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private SecondFactorService secondFactorService;

    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private SecondFactorStartupReset reset;

    @Test
    void allowedResetLineCarriesNoReasonAndNamesTheSettingInTheRequestSummary() {
        ReflectionTestUtils.setField(reset, "resetUserIds", "user1");
        when(userRepository.findLive("user1")).thenReturn(Optional.of(mock(User.class)));

        reset.run(null);

        ArgumentCaptor<Boolean> allowed = ArgumentCaptor.forClass(Boolean.class);
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).recordAs(eq("bootstrap"), eq(AuditLogService.ACTION_SECOND_FACTOR_RESET), eq("user1"),
                allowed.capture(), reason.capture(), summary.capture());
        assertThat(allowed.getValue()).isTrue();
        assertThat(reason.getValue()).isNull();
        assertThat(summary.getValue()).isEqualTo("quvi.auth.second-factor.reset-user-ids");
    }
}
