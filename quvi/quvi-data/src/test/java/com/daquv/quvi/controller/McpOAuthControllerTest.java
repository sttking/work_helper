package com.daquv.quvi.controller;

import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-06-08 ticket-less {@code /mcp/oauth/authorize} 가 브라우저의 *주변 session* 신원
 *  (예: 공용 'qv_dev')으로 grant 주인을 정하던 cross-identity 경로 차단. authorize 의 행위자 신원은
 *  오직 암호화 ticket 에서만 오며, ticket 없거나 해석 실패면 session 폴백 없이 거부한다.
 *
 * Rule: MC-C6
 */
@ExtendWith(MockitoExtension.class)
class McpOAuthControllerTest {

    @Mock private McpOAuthService oauthService;
    @InjectMocks private McpOAuthController controller;

    @Test
    void authorize_without_ticket_is_refused_and_does_not_start_authorization() {
        // When — ticket 없음
        ResponseEntity<?> resp = controller.authorize("qplay", null);

        // Then — redirect(302) 아님(안내 HTML), startAuthorization 미호출(session 폴백 금지)
        assertThat(resp.getStatusCode()).isNotEqualTo(HttpStatus.FOUND);
        assertThat(resp.getHeaders().getLocation()).isNull();
        verify(oauthService, never()).startAuthorization(any(), any());
    }

    @Test
    void authorize_with_blank_ticket_is_refused() {
        ResponseEntity<?> resp = controller.authorize("qplay", "   ");

        assertThat(resp.getHeaders().getLocation()).isNull();
        verify(oauthService, never()).startAuthorization(any(), any());
    }

    @Test
    void authorize_with_invalid_ticket_is_refused() {
        // Given — ticket 해석 실패(변조/만료)
        when(oauthService.resolveConsentTicket("bad-ticket", "qplay"))
                .thenThrow(new McpToolClient.McpClientException("유효하지 않은 consent ticket"));

        // When
        ResponseEntity<?> resp = controller.authorize("qplay", "bad-ticket");

        // Then — 안내 HTML, startAuthorization 미호출
        assertThat(resp.getHeaders().getLocation()).isNull();
        verify(oauthService, never()).startAuthorization(any(), any());
    }

    @Test
    void authorize_with_valid_ticket_starts_for_that_user() {
        // Given — ticket 이 운반한 chat 사용자
        when(oauthService.resolveConsentTicket("good-ticket", "qplay")).thenReturn("seoy0316@daquv.com");
        when(oauthService.startAuthorization("qplay", "seoy0316@daquv.com"))
                .thenReturn(new McpOAuthService.AuthorizationStart(
                        "https://q-play.daquv.com/oauth/authorize?response_type=code", "quvi_mcp_oauth_1=b; HttpOnly"));

        // When
        ResponseEntity<?> resp = controller.authorize("qplay", "good-ticket");

        // Then — AS authorize 로 302, 행위자는 ticket 의 사용자
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(resp.getHeaders().getLocation()).isNotNull();
        assertThat(resp.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isEqualTo("quvi_mcp_oauth_1=b; HttpOnly");
        verify(oauthService).startAuthorization(eq("qplay"), eq("seoy0316@daquv.com"));
    }

    @Test
    void authorize_when_authorization_server_unreachable_returns_guidance_page() {
        // Given — 유효한 ticket, 그러나 AS metadata 조회 실패(timeout·연결 불가)
        when(oauthService.resolveConsentTicket("good-ticket", "acme")).thenReturn("user1");
        when(oauthService.startAuthorization("acme", "user1"))
                .thenThrow(new McpToolClient.McpClientException("AS metadata 조회 실패"));

        MDC.put("requestId", "req-oauth-1");

        // When
        ResponseEntity<?> resp;
        try {
            resp = controller.authorize("acme", "good-ticket");
        } finally {
            MDC.clear();
        }

        // Then — 예외가 GlobalExceptionHandler 로 새지 않고 안내 HTML(200), 문장 끝에 로그를 찾을 오류 ID
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getHeaders().getLocation()).isNull();
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_HTML);
        assertThat((String) resp.getBody())
                .contains("인증 서버에 연결하지 못했습니다")
                .contains("(오류 ID: req-oauth-1)");
    }
}
