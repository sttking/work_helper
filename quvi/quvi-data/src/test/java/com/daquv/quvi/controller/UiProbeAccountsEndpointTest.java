package com.daquv.quvi.controller;

import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.dto.auth.UiProbeAccountDto;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.auth.SystemExpiry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — web_quvi 가 UI 점검 계정 목록을 묻는 자리({@code GET /api/auth/ui-probe-accounts})는 행위자 없이 API key
 *          로만 선다. key 가 없거나 틀리면 계정을 하나도 읽지 않고 거절하고, 맞으면 서비스가 모은 줄을 봉투에 담아 돌려준다.
 *
 * Rule: AR-I26
 */
class UiProbeAccountsEndpointTest {

    private UserService users;
    private MockMvc http;

    @BeforeEach
    void setUp() {
        ApiKeyGuard guard = mock(ApiKeyGuard.class);
        when(guard.verify(anyString())).thenReturn(Optional.empty());
        when(guard.verify(eq("qak_valid"))).thenReturn(Optional.of(mock(ApiKey.class)));
        users = mock(UserService.class);
        http = MockMvcBuilders.standaloneSetup(
                        new AuthController(mock(AuthService.class), mock(AuditLogService.class), users, guard,
                                new SystemExpiry(""), new DeploymentUiLanguage("ko"), null))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void withoutAWorkingKeyNothingIsReadAndTheCallIsRefused() throws Exception {
        http.perform(get("/api/auth/ui-probe-accounts")).andExpect(status().isUnauthorized());
        http.perform(get("/api/auth/ui-probe-accounts").header("Authorization", "Bearer forged"))
                .andExpect(status().isUnauthorized());
        http.perform(get("/api/auth/ui-probe-accounts").header("Authorization", "qak_valid"))
                .andExpect(status().isUnauthorized());

        verify(users, never()).uiProbeAccounts();
    }

    @Test
    void aWorkingKeyGetsTheRowsInTheSuccessEnvelope() throws Exception {
        when(users.uiProbeAccounts()).thenReturn(List.of(
                new UiProbeAccountDto("user1", 1, 3L, "Acme", List.of("UNIVERSE_ADMIN"))));

        http.perform(get("/api/auth/ui-probe-accounts").header("Authorization", "Bearer qak_valid"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].userId").value("user1"))
                .andExpect(jsonPath("$.data[0].uiProbe").value(1))
                .andExpect(jsonPath("$.data[0].universeId").value(3))
                .andExpect(jsonPath("$.data[0].universeName").value("Acme"))
                .andExpect(jsonPath("$.data[0].roles[0]").value("UNIVERSE_ADMIN"));
    }
}
