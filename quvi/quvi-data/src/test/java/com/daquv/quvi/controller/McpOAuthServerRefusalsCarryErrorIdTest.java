package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import com.daquv.quvi.config.filter.MdcFilter;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer.OAuthError;

/**
 * Purpose: invariant — MCP authorization server 의 모든 거절 본문(client 등록·token·introspect·동의 요청 확인·동의 결정)은
 *          그 요청의 ID 를 {@code errorId} 로 싣고, 거절(4xx)이라 {@code error_description} 문장은 건드리지 않는다.
 *
 * Rule: SS-I8
 */
class McpOAuthServerRefusalsCarryErrorIdTest {

    private static final String REQUEST_ID = "req-5678";
    private static final String DESCRIPTION = "redirect_uri 가 등록된 값과 다르다";

    private McpOAuthServer server;
    private McpOAuthServerController controller;

    @BeforeEach
    void setUp() {
        MDC.put(MdcFilter.REQUEST_ID_KEY, REQUEST_ID);
        server = mock(McpOAuthServer.class);
        controller = new McpOAuthServerController(server, mock(McpExternalIssuer.class));
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    private static OAuthError refusal(String code, boolean redirectable) {
        return new OAuthError(code, DESCRIPTION, redirectable);
    }

    private static void assertCarriesTheIdBesideTheUntouchedSentence(ResponseEntity<Map<String, Object>> response) {
        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody()).containsEntry("errorId", REQUEST_ID)
                .containsEntry("error_description", DESCRIPTION);
    }

    @Test
    void registerRefusal() {
        when(server.register(anyMap())).thenThrow(refusal("invalid_client_metadata", false));

        assertCarriesTheIdBesideTheUntouchedSentence(controller.register(Map.of()));
    }

    @Test
    void tokenRefusal() {
        when(server.token(anyMap(), any())).thenThrow(refusal("invalid_grant", false));

        assertCarriesTheIdBesideTheUntouchedSentence(controller.token(Map.of(), null));
    }

    @Test
    void tokenClientRefusal() {
        when(server.token(anyMap(), any())).thenThrow(refusal("invalid_client", false));

        assertCarriesTheIdBesideTheUntouchedSentence(controller.token(Map.of(), null));
    }

    @Test
    void introspectRefusal() {
        when(server.introspect(anyMap(), any())).thenThrow(refusal("invalid_client", false));

        assertCarriesTheIdBesideTheUntouchedSentence(controller.introspect(Map.of(), null));
    }

    @Test
    void authorizeRequestRefusal() {
        when(server.validateAuthorize(anyMap())).thenThrow(refusal("invalid_request", false));

        assertCarriesTheIdBesideTheUntouchedSentence(controller.authorizeRequest(Map.of()));
    }

    @Test
    void authorizeDecisionRefusalThatRedirects() {
        when(server.validateAuthorize(anyMap())).thenThrow(refusal("invalid_scope", true));
        when(server.redirectWith(anyString(), anyMap())).thenReturn("https://client.example.com/cb?error=invalid_scope");
        Map<String, String> params = Map.of("redirect_uri", "https://client.example.com/cb", "state", "s1");

        ResponseEntity<Map<String, Object>> response =
                controller.authorizeDecision(params, new MockHttpServletRequest());

        assertCarriesTheIdBesideTheUntouchedSentence(response);
        assertThat(response.getBody()).containsKey("location");
    }
}
