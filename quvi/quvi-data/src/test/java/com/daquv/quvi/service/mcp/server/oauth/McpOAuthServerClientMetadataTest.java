package com.daquv.quvi.service.mcp.server.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.mcp.oauth.PkceUtil;
import com.daquv.quvi.service.mcp.server.McpSurface;

/**
 * Purpose: invariant — 허용 호스트를 정한 배포는 client_id 가 문서 주소인 client(CIMD)를 받아, 그 문서가 말한 redirect_uri 로만
 * 인가하고 같은 client_id 로 code 를 token 으로 바꾼다. 인가 서버 metadata 는 지원할 때만 그것을 알리고, 허용 호스트 밖의 주소나 꺼진
 * 배포에서는 그 주소가 client 가 아니다.
 *
 * Rule: MSF-IA2, MSF-IA3
 */
class McpOAuthServerClientMetadataTest {

    private static final String BASE = "https://quvi.example.com";
    private static final String USER = "kim";
    private static final String CLIENT_ID = "https://app.example.com/oauth/client.json";
    private static final String CALLBACK = "https://app.example.com/callback";
    private static final String DOC = "{\"client_id\":\"" + CLIENT_ID + "\",\"client_name\":\"Example App\","
            + "\"redirect_uris\":[\"" + CALLBACK + "\"]}";

    private final Map<String, String> store = new HashMap<>();
    private McpOAuthServer enabled;
    private McpOAuthServer disabled;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> store.get(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
        doAnswer(inv -> store.put(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        UserRepository users = mock(UserRepository.class);
        when(users.findLive(anyString())).thenReturn(Optional.empty());
        when(users.findLive(USER)).thenReturn(Optional.of(new User(USER, "pw", USER, false)));
        McpOAuthSigningKey signingKey = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), mock(DeploymentSecrets.class));
        McpOAuthTokens tokens = new McpOAuthTokens(signingKey);
        McpOAuthGrantStore grants = new McpOAuthGrantStore(textStore, InMemoryGrantRows.create(), mock(OAuthCodeUseRepository.class));
        McpOAuthFrontResource noFront = new McpOAuthFrontResource("", "", "", "");
        enabled = new McpOAuthServer(tokens, grants, users, noFront,
                new McpClientMetadataDocuments(url -> DOC, Clock.systemUTC(), "app.example.com"), new PublicBaseUrl(BASE));
        disabled = new McpOAuthServer(tokens, grants, users, noFront,
                new McpClientMetadataDocuments(url -> DOC, Clock.systemUTC(), ""), new PublicBaseUrl(BASE));
    }

    @Test
    void metadataAdvertisesCimdOnlyWhereItIsSupported() {
        assertThat(enabled.authorizationServerMetadata()).containsEntry("client_id_metadata_document_supported", true);
        assertThat(disabled.authorizationServerMetadata()).doesNotContainKey("client_id_metadata_document_supported");
    }

    @Test
    void aDocumentClientAuthorizesAndExchangesItsCodeUnderTheSameClientId() {
        String verifier = PkceUtil.newVerifier();

        McpOAuthServer.AuthorizeRequest request = enabled.validateAuthorize(
                authorize(CLIENT_ID, CALLBACK, PkceUtil.challengeS256(verifier)));
        String code = enabled.issueCode(USER, request, null);
        McpOAuthServer.TokenResponse token = enabled.token(Map.of("grant_type", "authorization_code",
                "client_id", CLIENT_ID, "code", code, "redirect_uri", CALLBACK, "code_verifier", verifier), null);

        assertThat(request.clientName()).isEqualTo("Example App");
        assertThat(enabled.verifyAccess(token.accessToken(), McpSurface.DATA)).isPresent();
    }

    @Test
    void aRedirectTheDocumentDoesNotListIsRefused_withoutBeingRedirectedThere() {
        assertThatThrownBy(() -> enabled.validateAuthorize(
                authorize(CLIENT_ID, "https://evil.example/callback", PkceUtil.challengeS256(PkceUtil.newVerifier()))))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class, e -> {
                    assertThat(e.code()).isEqualTo("invalid_request");
                    assertThat(e.redirectable()).isFalse();
                });
    }

    @Test
    void anAddressOutsideTheTrustedHostsOrOnADeploymentWithoutCimdIsNoClient() {
        String challenge = PkceUtil.challengeS256(PkceUtil.newVerifier());

        assertThatThrownBy(() -> disabled.validateAuthorize(authorize(CLIENT_ID, CALLBACK, challenge)))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class, e -> assertThat(e.code()).isEqualTo("invalid_client"));
        assertThatThrownBy(() -> enabled.validateAuthorize(
                authorize("https://elsewhere.example.com/client.json", CALLBACK, challenge)))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class, e -> assertThat(e.code()).isEqualTo("invalid_client"));
    }

    private static Map<String, String> authorize(String clientId, String redirectUri, String challenge) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", redirectUri);
        params.put("code_challenge", challenge);
        params.put("code_challenge_method", "S256");
        params.put("resource", BASE + "/mcp/data");
        params.put("state", "s");
        return params;
    }

    private static String key(Object type, Object entityId, Object field) {
        return type + "|" + entityId + "|" + field;
    }
}
