package com.daquv.quvi.controller;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.McpUserGrant;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;
import com.daquv.quvi.service.mcp.oauth.RefreshTurns;
import com.daquv.quvi.service.mcp.oauth.OAuthDiscoveryService;
import com.daquv.quvi.service.mcp.oauth.OAuthEndpoints;
import com.daquv.quvi.service.mcp.oauth.OAuthTokenClient;
import com.daquv.quvi.service.mcp.oauth.OAuthTokenResponse;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP Server OAuth 의 grant 는 인증 주소를 연 그 브라우저로 callback 이 돌아올 때만 남는다.
 *  authorize 의 302 를 따라가지 않고 AS 주소만 떼어 다른 사람에게 건네면, 그 사람의 동의는 건넨 사람의 grant 로 남지 않는다.
 *
 * Rule: MC-C6
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class McpOAuthCallbackBrowserBindingTest {

    @Mock private RemoteMcpServerRepository serverRepository;
    @Mock private McpUserGrantRepository grantRepository;
    @Mock private McpAuthStateRepository authStateRepository;
    @Mock private OAuthDiscoveryService discoveryService;
    @Mock private OAuthTokenClient tokenClient;

    private static final OAuthEndpoints ENDPOINTS = new OAuthEndpoints(
            "https://as.example", "https://as.example/authorize", "https://as.example/token", List.of("S256"));

    private final Map<String, McpAuthState> states = new HashMap<>();
    private McpOAuthService service;
    private McpOAuthController controller;

    @BeforeEach
    void setUp() {
        SecretCipher cipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)), false);
        service = new McpOAuthService(serverRepository, grantRepository, authStateRepository,
                discoveryService, tokenClient, cipher,
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                new PublicBaseUrl("https://quvi.example"), TransactionOperations.withoutTransaction(),
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));
        controller = new McpOAuthController(service);

        RemoteMcpServer server = RemoteMcpServer.builder()
                .id(1L).alias("acme").endpoint("https://as.example/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("quvi")
                .oauthClientSecretEnc(cipher.encrypt("client-secret")).build();
        when(serverRepository.findByAlias("acme")).thenReturn(Optional.of(server));
        when(serverRepository.findById(1L)).thenReturn(Optional.of(server));
        when(discoveryService.resolve(server)).thenReturn(ENDPOINTS);
        when(authStateRepository.save(any())).thenAnswer(inv -> {
            McpAuthState s = inv.getArgument(0);
            states.put(s.getState(), s);
            return s;
        });
        when(authStateRepository.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(states.get(inv.<String>getArgument(0))));
        when(authStateRepository.consumeState(anyString()))
                .thenAnswer(inv -> states.remove(inv.<String>getArgument(0)) != null ? 1 : 0);
        when(authStateRepository.consumeConsentTicket(anyString(), anyString(), anyLong()))
                .thenAnswer(inv -> states.remove(inv.<String>getArgument(0)) != null ? 1 : 0);
        when(tokenClient.exchangeCode(anyString(), anyString(), anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new OAuthTokenResponse("access-tok", "refresh-tok", 3600, null));
        when(grantRepository.findByUserIdAndMcpServerId(anyString(), anyLong())).thenReturn(Optional.empty());
    }

    private record Started(String state, String setCookie) {
        Cookie cookie() {
            String pair = setCookie.split(";", 2)[0];
            int eq = pair.indexOf('=');
            return new Cookie(pair.substring(0, eq), pair.substring(eq + 1));
        }
    }

    private Started authorize(String userId) {
        String ticket = service.mintConsentTicket(serverRepository.findByAlias("acme").orElseThrow(), userId);
        ResponseEntity<?> resp = controller.authorize("acme", ticket);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        String state = UriComponentsBuilder.fromUri(resp.getHeaders().getLocation()).build()
                .getQueryParams().getFirst("state");
        return new Started(state, resp.getHeaders().getFirst(HttpHeaders.SET_COOKIE));
    }

    private ResponseEntity<String> callback(String state, Cookie... browserCookies) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (browserCookies.length > 0) {
            request.setCookies(browserCookies);
        }
        return controller.callback("auth-code", state, null, request);
    }

    @Test
    void authorizeSetsAShortLivedHttpOnlyLaxCookieWithoutAPath() {
        String setCookie = authorize("user1").setCookie();

        assertThat(setCookie).startsWith(McpOAuthService.BROWSER_COOKIE_PREFIX + "1=")
                .contains("HttpOnly").contains("SameSite=Lax").contains("Secure").contains("Max-Age=600")
                .doesNotContain("Path=");
    }

    @Test
    void callbackFromTheBrowserThatStartedStoresTheGrantForTheTicketsPerson() {
        Started started = authorize("user1");

        ResponseEntity<String> page = callback(started.state(), started.cookie());

        assertThat(page.getBody()).contains("계정 연결이 완료되었습니다");
        ArgumentCaptor<McpUserGrant> saved = ArgumentCaptor.forClass(McpUserGrant.class);
        verify(grantRepository).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo("user1");
    }

    @Test
    void callbackWithoutTheStartingBrowsersCookieIsRefusedAndBurnsTheState() {
        Started started = authorize("user1");

        ResponseEntity<String> page = callback(started.state());

        assertThat(page.getBody()).contains("연결에 실패했습니다");
        verify(tokenClient, never()).exchangeCode(any(), any(), any(), any(), any(), any(), any());
        verify(grantRepository, never()).save(any());
        // 그 state 는 이제 원래 브라우저에서도 쓰이지 않는다
        assertThat(callback(started.state(), started.cookie()).getBody()).contains("연결에 실패했습니다");
        verify(grantRepository, never()).save(any());
    }

    @Test
    void callbackCarryingAnotherConsentsCookieIsRefused() {
        // user2 의 브라우저엔 제 consent 의 cookie 가 있다 — user1 이 건넨 AS 주소로 돌아와도 그 cookie 는 맞지 않는다
        Started handedOver = authorize("user1");
        Started own = authorize("user2");

        ResponseEntity<String> page = callback(handedOver.state(), own.cookie());

        assertThat(page.getBody()).contains("연결에 실패했습니다");
        verify(grantRepository, never()).save(any());
    }
}
