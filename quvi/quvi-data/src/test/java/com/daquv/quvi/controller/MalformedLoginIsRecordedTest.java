package com.daquv.quvi.controller;

import com.daquv.quvi.i18n.DeploymentUiLanguage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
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
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.auth.SystemExpiry;

/**
 * Purpose: invariant — 비밀번호 로그인은 요청 형식에서 거절되어도(너무 긴 id, 빈 칸) 자칭한 id 로 막힌 로그인 한 줄을 남긴다.
 * 앞단의 주소별 한도는 그 거절도 실패로 세므로, 남지 않으면 표에 없는 실패로 주소가 막힌다.
 *
 * Rule: AU-I8
 */
class MalformedLoginIsRecordedTest {

    private final List<String> lines = new ArrayList<>();
    private MockMvc http;

    @BeforeEach
    void setUp() {
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(i -> lines.add(i.getArgument(0) + " " + i.getArgument(1) + " " + i.getArgument(2)
                + " allowed=" + i.getArgument(3)))
                .when(audit).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        doAnswer(i -> lines.add("entrance " + i.getArgument(0)))
                .when(audit).record(anyString(), any(), anyBoolean(), any(), any());
        http = MockMvcBuilders.standaloneSetup(new AuthController(mock(AuthService.class), audit,
                        mock(UserService.class), mock(ApiKeyGuard.class), new SystemExpiry(""), new DeploymentUiLanguage("ko"), null))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class)))
                .build();
    }

    @Test
    void anOverLongIdIsRecordedAsABlockedLoginCutToTheActorWidth() throws Exception {
        String longId = "u".repeat(150);

        http.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + longId + "\",\"password\":\"pw\"}"))
                .andExpect(status().isBadRequest());

        assertThat(lines).containsExactly("u".repeat(100) + " login password allowed=false");
    }

    @Test
    void aBlankPasswordIsRecordedAsABlockedLoginUnderTheClaimedId() throws Exception {
        http.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"user1\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest());

        assertThat(lines).containsExactly("user1 login password allowed=false");
    }
}
