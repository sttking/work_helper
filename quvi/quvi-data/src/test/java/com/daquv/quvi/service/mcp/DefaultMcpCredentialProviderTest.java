package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.mcp.oauth.McpConsentRequiredException;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 인증 2점 모델 + discovery 무인증. OAUTH 모드에서
 *  {@code userId==null}(discovery)은 비-사용자 자격을 만들지 않고 헤더를 비운다(2026-06-09 client_credentials
 *  제거). blank 는 chat 신원 해석 실패이므로 fail-closed 로 거부 — 공용/타인 grant 로 진행하지 않는다.
 *
 * Rule: MC-A3, MC-A4, MC-A5, MC-C5, MC-M1
 */
@ExtendWith(MockitoExtension.class)
class DefaultMcpCredentialProviderTest {

    @Mock private McpOAuthService oauthService;
    @InjectMocks private DefaultMcpCredentialProvider provider;

    private RemoteMcpServer oauthServer() {
        return RemoteMcpServer.builder().id(1L).alias("qplay")
                .endpoint("https://q-play.daquv.com/mcp").authMode(McpAuthMode.OAUTH).build();
    }

    private RemoteMcpServer noneServer() {
        return RemoteMcpServer.builder().id(2L).alias("open")
                .endpoint("https://open.example/mcp").authMode(McpAuthMode.NONE).build();
    }

    @Test
    void none_mode_has_no_authorization_header() {
        assertThat(provider.authorizationHeader(noneServer(), "anyone@daquv.com")).isEmpty();
    }

    @Test
    void oauth_null_user_sends_no_auth_for_discovery() {
        // Given — null = discovery/시스템 컨텍스트. quvi-data 는 비-사용자 자격을 보유하지 않는다.
        RemoteMcpServer server = oauthServer();

        // When / Then — Authorization 헤더 없음 (파트너 계약: list/initialize 무인증). userAccessToken 미조회.
        assertThat(provider.authorizationHeader(server, null)).isEmpty();
        verify(oauthService, never()).userAccessToken(any(), any());
    }

    @Test
    void oauth_blank_user_is_refused_without_grant_lookup() {
        // Given
        RemoteMcpServer server = oauthServer();

        // When / Then — blank 신원은 fail-closed 로 거부, grant 조회로 진행하지 않음
        assertThatThrownBy(() -> provider.authorizationHeader(server, "   "))
                .isInstanceOf(McpToolClient.McpClientException.class);
        verify(oauthService, never()).userAccessToken(any(), any());
    }

    @Test
    void oauth_known_user_with_grant_returns_per_user_bearer() {
        // Given
        RemoteMcpServer server = oauthServer();
        when(oauthService.userAccessToken(server, "seoy0316@daquv.com"))
                .thenReturn(Optional.of("user-tok"));

        // When / Then
        assertThat(provider.authorizationHeader(server, "seoy0316@daquv.com"))
                .contains("Bearer user-tok");
    }

    @Test
    void oauth_user_without_grant_signals_consent_required() {
        // Given — grant 없음
        RemoteMcpServer server = oauthServer();
        when(oauthService.userAccessToken(server, "seoy0316@daquv.com")).thenReturn(Optional.empty());
        when(oauthService.authorizeInitUrl(server, "seoy0316@daquv.com"))
                .thenReturn("https://quvi.example/v3/mcp/oauth/authorize?server=qplay&ticket=xxx");

        // When / Then
        assertThatThrownBy(() -> provider.authorizationHeader(server, "seoy0316@daquv.com"))
                .isInstanceOf(McpConsentRequiredException.class);
    }
}
