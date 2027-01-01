package com.daquv.quvi.service.mcp.server.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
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
 * Purpose: invariant — 앞단 proxy 를 두 번째 resource 로 받아도 그 audience 로 낸 token 은 QUVI 의 어떤 MCP 표면에서도 통과하지
 * 않는다(passthrough 금지). 그 proxy 의 client 만 그 token 의 주인을 introspection 으로 알 수 있고 자기 resource 의 token 만
 * 활성으로 답하며, 권한이 거둬지면 비활성이다. 그 client 는 비밀을 보여야 token 을 받고(code 교환도 refresh 도, 요청이 client_id
 * 를 빼도) 자기 resource 만 요청할 수 있다. 설정이 일부만 있거나 QUVI 자신의 주소와 같으면 켜지지 않고, 꺼져 있으면 지금과
 * 같다.
 *
 * Rule: MF-A1, MF-I3, MSF-IA8, MSF-IA9
 */
class McpOAuthFrontResourceTest {

    private static final String BASE = "https://quvi.example.com";
    private static final String FRONT = "https://mcp.example.com/mcp";
    private static final String CLIENT = "mcp-fuse";
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String USER = "kim";

    private final Map<String, String> store = new HashMap<>();
    private McpOAuthGrantStore grants;
    private McpOAuthServer server;
    private McpOAuthSigningKey signingKey;
    private TextStoreService textStore;
    private UserRepository users;

    @BeforeEach
    void setUp() {
        textStore = mock(TextStoreService.class);
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> store.get(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
        doAnswer(inv -> store.put(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        doAnswer(inv -> store.keySet().removeIf(k -> k.startsWith(inv.getArgument(0) + "|" + inv.getArgument(1) + "|")))
                .when(textStore).deleteByEntity(any(TextStoreEntityType.class), anyString());
        // 저장소의 접두 조회는 LIKE 라 '_' 가 아무 글자에 맞는다 — 그 느슨함까지 흉내 낸다.
        when(textStore.listEntityIdsByPrefix(any(TextStoreEntityType.class), anyString())).thenAnswer(inv -> {
            String head = inv.getArgument(0) + "|";
            Pattern like = Pattern.compile(Pattern.quote(inv.getArgument(1).toString()).replace("_", "\\E.\\Q") + ".*");
            return store.keySet().stream().filter(k -> k.startsWith(head))
                    .map(k -> k.substring(head.length(), k.indexOf('|', head.length())))
                    .filter(id -> like.matcher(id).matches()).distinct().toList();
        });
        doAnswer(inv -> {
            List<String> ids = inv.getArgument(1);
            ids.forEach(id -> store.keySet().removeIf(k -> k.startsWith(inv.getArgument(0) + "|" + id + "|")));
            return null;
        }).when(textStore).deleteByEntityIds(any(TextStoreEntityType.class), anyList());
        users = mock(UserRepository.class);
        when(users.findLive(anyString())).thenReturn(Optional.empty());
        when(users.findLive(USER)).thenReturn(Optional.of(new User(USER, "pw", USER, false)));
        signingKey = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), mock(DeploymentSecrets.class));
        grants = new McpOAuthGrantStore(textStore, InMemoryGrantRows.create(), mock(OAuthCodeUseRepository.class));
        server = serverWith(front(FRONT, "Acme MCP", CLIENT, sha256(SECRET)));
    }

    private McpOAuthServer serverWith(McpOAuthFrontResource front) {
        return new McpOAuthServer(new McpOAuthTokens(signingKey), grants, users, front,
                new McpClientMetadataDocuments(url -> "", Clock.systemUTC(), ""), new PublicBaseUrl(BASE));
    }

    private static McpOAuthFrontResource front(String url, String name, String clientId, String hash) {
        return new McpOAuthFrontResource(url, name, clientId, hash);
    }

    @Test
    void theFrontClientGetsATokenForItsResource_andThatTokenOpensNoQuviSurface() {
        String access = frontAccess();

        for (McpSurface surface : McpSurface.values()) {
            assertThat(server.verifyAccess(access, surface)).as(surface.name()).isEmpty();
        }
        assertThat(server.validateAuthorize(authorize(CLIENT, FRONT)).resourceName()).isEqualTo("Acme MCP");
    }

    @Test
    void theFrontClientCannotAskForAQuviResource() {
        for (String resource : List.of(BASE, BASE + "/mcp/data", BASE + "/mcp")) {
            assertThatThrownBy(() -> server.validateAuthorize(authorize(CLIENT, resource)))
                    .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                            e -> assertThat(e.code()).isEqualTo("invalid_target"));
        }
    }

    @Test
    void theFrontClientNeedsItsSecretAtTheTokenEndpoint_inTheFormOrAsBasic() {
        String verifier = PkceUtil.newVerifier();
        String code = codeFor(verifier);

        assertThatThrownBy(() -> server.token(exchange(code, verifier, null), null))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
        assertThatThrownBy(() -> server.token(exchange(code, verifier, "wrong"), null))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));

        // 위의 실패는 code 를 쓰지 않는다 — 비밀을 보인 요청만 code 를 쓴다. 이번엔 Basic 으로.
        Map<String, String> noClientInForm = new LinkedHashMap<>(exchange(code, verifier, null));
        noClientInForm.remove("client_id");
        assertThat(server.token(noClientInForm, basic(CLIENT, SECRET)).accessToken()).isNotBlank();
    }

    @Test
    void theFrontClientNeedsItsSecretToRefresh_evenWhenTheRequestLeavesOutItsClientId() {
        String verifier = PkceUtil.newVerifier();
        String refresh = server.token(exchange(codeFor(verifier), verifier, SECRET), null).refreshToken();

        Map<String, String> bare = Map.of("grant_type", "refresh_token", "refresh_token", refresh);
        assertThatThrownBy(() -> server.token(bare, null))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
        assertThatThrownBy(() -> server.token(bare, basic("someone-else", "x")))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
        Map<String, String> wrong = new LinkedHashMap<>(bare);
        wrong.put("client_id", CLIENT);
        wrong.put("client_secret", "wrong");
        assertThatThrownBy(() -> server.token(wrong, null))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));

        // 거절된 요청은 권한을 돌리지 않는다 — 같은 refresh token 이 비밀을 보이면 그대로 통한다.
        assertThat(server.token(bare, basic(CLIENT, SECRET)).accessToken()).isNotBlank();
    }

    @Test
    void theFrontClientsCodeIsNotExchangedUnderAnotherClientsBasicCredentials() {
        String verifier = PkceUtil.newVerifier();
        String code = codeFor(verifier);

        assertThatThrownBy(() -> server.token(exchange(code, verifier, null), basic("someone-else", "x")))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
    }

    @Test
    void anotherClientsTokenRequestNeedsNoSecret() {
        String clientId = (String) server.register(Map.of("client_name", "Claude Code",
                "redirect_uris", List.of("http://127.0.0.1:33418/callback"))).get("client_id");
        String verifier = PkceUtil.newVerifier();
        Map<String, String> params = authorize(clientId, BASE + "/mcp/data");
        params.put("redirect_uri", "http://127.0.0.1:33418/callback");
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        String code = server.issueCode(USER, server.validateAuthorize(params), null);

        Map<String, String> form = Map.of("grant_type", "authorization_code", "client_id", clientId, "code", code,
                "redirect_uri", "http://127.0.0.1:33418/callback", "code_verifier", verifier);

        assertThat(server.token(form, null).accessToken()).isNotBlank();
    }

    @Test
    void introspectionAnswersOnlyTheFrontClient_andOnlyForTokensOfItsResource() {
        String access = frontAccess();

        Map<String, Object> active = server.introspect(Map.of("token", access), basic(CLIENT, SECRET));
        assertThat(active).containsEntry("active", true).containsEntry("sub", USER).containsEntry("iss", BASE)
                .containsEntry("aud", FRONT).containsKey("exp").hasSize(5);

        // 남의 token — QUVI 표면용 token — 을 들고 와도 사람을 알려 주지 않는다.
        String quviClient = (String) server.register(Map.of("client_name", "Claude Code",
                "redirect_uris", List.of("http://127.0.0.1:33418/callback"))).get("client_id");
        String verifier = PkceUtil.newVerifier();
        Map<String, String> params = authorize(quviClient, BASE + "/mcp/data");
        params.put("redirect_uri", "http://127.0.0.1:33418/callback");
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        String code = server.issueCode(USER, server.validateAuthorize(params), null);
        String quviAccess = server.token(Map.of("grant_type", "authorization_code", "client_id", quviClient,
                "code", code, "redirect_uri", "http://127.0.0.1:33418/callback", "code_verifier", verifier), null)
                .accessToken();

        assertThat(server.introspect(Map.of("token", quviAccess), basic(CLIENT, SECRET)))
                .isEqualTo(Map.of("active", false));
        assertThat(server.introspect(Map.of("token", "not-a-token"), basic(CLIENT, SECRET)))
                .isEqualTo(Map.of("active", false));
        assertThatThrownBy(() -> server.introspect(Map.of("token", access), basic(CLIENT, "wrong")))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_client"));
        assertThatThrownBy(() -> server.introspect(Map.of("token", access), null))
                .isInstanceOf(McpOAuthServer.OAuthError.class);
    }

    @Test
    void aRevokedGrantOrADeletedUserIsInactive() {
        String access = frontAccess();
        assertThat(server.introspect(Map.of("token", access), basic(CLIENT, SECRET))).containsEntry("active", true);

        when(users.findLive(USER)).thenReturn(Optional.empty());
        assertThat(server.introspect(Map.of("token", access), basic(CLIENT, SECRET)))
                .isEqualTo(Map.of("active", false));

        when(users.findLive(USER)).thenReturn(Optional.of(new User(USER, "pw", USER, false)));
        grants.revokeAllFor(USER);
        assertThat(server.introspect(Map.of("token", access), basic(CLIENT, SECRET)))
                .isEqualTo(Map.of("active", false));
    }

    @Test
    void whenTurnedOff_theFrontResourceIsUnknownAndIntrospectionRefusesEveryone() {
        McpOAuthServer off = serverWith(front("", "", "", ""));

        assertThatThrownBy(() -> off.validateAuthorize(authorize(CLIENT, FRONT)))
                .isInstanceOf(McpOAuthServer.OAuthError.class);
        assertThatThrownBy(() -> off.introspect(Map.of("token", "x"), basic(CLIENT, SECRET)))
                .isInstanceOf(McpOAuthServer.OAuthError.class);
        assertThat(off.authorizationServerMetadata()).doesNotContainKey("introspection_endpoint")
                .containsEntry("token_endpoint_auth_methods_supported", List.of("none"));
        assertThat(server.authorizationServerMetadata())
                .containsEntry("introspection_endpoint", BASE + "/oauth/introspect");
    }

    @Test
    void aPartialOrMalformedConfigurationDoesNotTurnItOn() {
        assertThat(front(FRONT, "Acme MCP", CLIENT, "").enabled()).isFalse();
        assertThat(front(FRONT, "Acme MCP", "", sha256(SECRET)).enabled()).isFalse();
        assertThat(front("", "Acme MCP", CLIENT, sha256(SECRET)).enabled()).isFalse();
        // 비밀 원문을 해시 자리에 넣은 흔한 실수 — 조용히 인증이 안 되는 대신 꺼진다.
        assertThat(front(FRONT, "Acme MCP", CLIENT, SECRET.substring(0, 20)).enabled()).isFalse();
        assertThat(front("ftp://mcp.example.com", "Acme MCP", CLIENT, sha256(SECRET)).enabled()).isFalse();
        assertThat(front(FRONT + "?x=1", "Acme MCP", CLIENT, sha256(SECRET)).enabled()).isFalse();
        assertThat(front(FRONT, "Acme MCP", CLIENT, sha256(SECRET)).enabled()).isTrue();
    }

    @Test
    void anAddressThatIsQuvisOwnIsNotTurnedOn_becauseItsTokensWouldOpenQuviSurfaces() {
        for (String url : List.of(BASE, BASE + "/", BASE + "/mcp/data", BASE + "/mcp")) {
            McpOAuthServer same = serverWith(front(url, "Acme MCP", CLIENT, sha256(SECRET)));

            assertThatThrownBy(() -> same.introspect(Map.of("token", "x"), basic(CLIENT, SECRET)))
                    .as(url).isInstanceOf(McpOAuthServer.OAuthError.class);
        }
    }

    @Test
    void theSecretIsComparedAsItsHash_neverStoredAsPlaintext() {
        McpOAuthFrontResource f = front(FRONT, "Acme MCP", CLIENT, sha256(SECRET).toUpperCase());

        assertThat(f.authenticates(CLIENT, SECRET)).isTrue();
        assertThat(f.authenticates(CLIENT, SECRET + " ")).isFalse();
        assertThat(f.authenticates("other", SECRET)).isFalse();
        assertThat(f.authenticates(CLIENT, null)).isFalse();
        assertThat(f.redirectUri()).isEqualTo(FRONT + "/connect/identify");
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private String frontAccess() {
        String verifier = PkceUtil.newVerifier();
        return server.token(exchange(codeFor(verifier), verifier, SECRET), null).accessToken();
    }

    private String codeFor(String verifier) {
        Map<String, String> params = authorize(CLIENT, FRONT);
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        return server.issueCode(USER, server.validateAuthorize(params), null);
    }

    private static Map<String, String> authorize(String clientId, String resource) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", FRONT + "/connect/identify");
        params.put("code_challenge", PkceUtil.challengeS256(PkceUtil.newVerifier()));
        params.put("code_challenge_method", "S256");
        params.put("resource", resource);
        params.put("state", "s");
        return params;
    }

    private static Map<String, String> exchange(String code, String verifier, String secret) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("client_id", CLIENT);
        form.put("code", code);
        form.put("redirect_uri", FRONT + "/connect/identify");
        form.put("code_verifier", verifier);
        if (secret != null) {
            form.put("client_secret", secret);
        }
        return form;
    }

    private static String basic(String id, String secret) {
        return "Basic " + Base64.getEncoder().encodeToString((id + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String key(Object type, Object entityId, Object field) {
        return type + "|" + entityId + "|" + field;
    }
}
