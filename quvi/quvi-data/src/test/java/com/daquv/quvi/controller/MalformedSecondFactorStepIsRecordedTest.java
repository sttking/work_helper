package com.daquv.quvi.controller;

import com.daquv.quvi.service.auth.PasswordLogin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;

/**
 * Purpose: invariant — 2차 인증 단계(코드 확인·등록 시작·등록 확인)는 요청 형식에서 거절되어도(빈 코드, 빈 증표) 막힌 로그인 한
 * 줄을 남긴다. 증표가 서면 그 사람으로, 증표가 비었으면 행위자를 모르는 채로 남는다.
 *
 * Rule: AU-I8
 */
class MalformedSecondFactorStepIsRecordedTest {

    private final List<String> lines = new ArrayList<>();
    private MockMvc http;

    @BeforeEach
    void setUp() {
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(i -> lines.add(i.getArgument(0) + " " + i.getArgument(1) + " " + i.getArgument(2)
                + " allowed=" + i.getArgument(3)))
                .when(audit).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        doAnswer(i -> lines.add("unknown " + i.getArgument(0) + " " + i.getArgument(1)
                + " allowed=" + i.getArgument(2)))
                .when(audit).record(anyString(), any(), anyBoolean(), any(), any());
        SecondFactorTicket ticket = mock(SecondFactorTicket.class);
        when(ticket.requireUser(any(), any()))
                .thenThrow(new BusinessException(ExceptionMessage.SECOND_FACTOR_TICKET_INVALID));
        doAnswer(i -> "user1").when(ticket).requireUser(eq("sf1.ok"), any());
        http = MockMvcBuilders.standaloneSetup(new SecondFactorController(mock(SecondFactorService.class), ticket,
                        mock(AuthService.class), audit, mock(ApiKeyGuard.class), new PasswordLogin(true)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class)))
                .build();
    }

    @Test
    void aWhitespaceCodeIsRecordedAsABlockedLoginUnderTheTicketsUser() throws Exception {
        http.perform(post("/api/auth/second-factor/verify").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeToken\":\"sf1.ok\",\"otp\":\"   \"}"))
                .andExpect(status().isBadRequest());

        assertThat(lines).containsExactly("user1 login second-factor allowed=false");
    }

    @Test
    void aBlankTicketAtEnrollmentConfirmIsRecordedWithTheActorUnknown() throws Exception {
        http.perform(post("/api/auth/second-factor/enroll/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeToken\":\"\",\"otp\":\"123456\"}"))
                .andExpect(status().isBadRequest());

        assertThat(lines).containsExactly("unknown login second-factor allowed=false");
    }

    @Test
    void aBlankTicketAtEnrollmentBeginIsRecordedWithTheActorUnknown() throws Exception {
        http.perform(post("/api/auth/second-factor/enroll/begin").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeToken\":\" \"}"))
                .andExpect(status().isBadRequest());

        assertThat(lines).containsExactly("unknown login second-factor allowed=false");
    }
}
