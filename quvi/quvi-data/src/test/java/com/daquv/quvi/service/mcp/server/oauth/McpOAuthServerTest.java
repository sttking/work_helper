package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.AccountRows;
import com.daquv.quvi.repository.McpOAuthGrantRepository;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.mcp.oauth.PkceUtil;
import com.daquv.quvi.service.mcp.server.McpSurface;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP 의 신원은 사람이 동의해 내준 token 이고, 그 token 은 동의한 그 client·그 표면에만 선다.
 * authorization code 는 한 번만, PKCE verifier 와 redirect_uri 가 맞을 때만 token 이 된다 — 거절된 교환이나 권한 저장 실패는
 * code 를 소진하지 않아 정상 client 가 같은 code 로 다시 바꿀 수 있다. 이미 쓰인 refresh 가 다시 오면
 * 그 권한이 거둬져 그 권한의 access 도 서지 않는다. 비밀번호가 바뀌기 전의 동의는 그 뒤에 교환해도 권한이 되지 않는다. token 은 동의할 때의 권한 속성을 들고 다닌다. 인증 없는 client 등록은 https·loopback http·앱의 private-use scheme 의
 * redirect_uri 만 받는다 — 원격 평문 http 나 브라우저·OS 가 스스로 여는 scheme 은 거절된다.
 *
 * Rule: MSF-IA2, MSF-IA4, MSF-IA6
 */
class McpOAuthServerTest {

    private static final String BASE = "https://quvi.example.com";
    private static final String USER = "kim";
    private static final String REDIRECT = "http://127.0.0.1:33418/callback";

    private final Map<String, String> store = new HashMap<>();
    // quvi_oauth_code_use — 기본키 충돌로 한 번만 들어간다. instance 들이 함께 쓴다.
    private final Set<String> usedCodes = new HashSet<>();
    private OAuthCodeUseRepository codeUses;
    private McpOAuthGrantRepository grantRows;
    private McpOAuthServer server;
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

        grantRows = InMemoryGrantRows.create();
        codeUses = mock(OAuthCodeUseRepository.class);
        when(codeUses.insert(anyString(), anyLong())).thenAnswer(inv -> {
            if (!usedCodes.add(inv.getArgument(0))) {
                throw new DataIntegrityViolationException("duplicate key");
            }
            return 1;
        });
        when(codeUses.existsById(anyString())).thenAnswer(inv -> usedCodes.contains(inv.<String>getArgument(0)));
        when(codeUses.deleteOne(anyString())).thenAnswer(inv -> usedCodes.remove(inv.<String>getArgument(0)) ? 1 : 0);

        users = mock(UserRepository.class);
        when(users.findLive(anyString())).thenReturn(Optional.empty());
        when(users.findLive(USER)).thenReturn(Optional.of(new User(USER, "pw", USER, false)));


        server = newServer();
    }

    /** 같은 DB(store)와 같은 서명 키를 쓰는 또 하나의 instance. */
    private McpOAuthServer newServer() {
        McpOAuthSigningKey signingKey = new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), mock(DeploymentSecrets.class));
        return new McpOAuthServer(new McpOAuthTokens(signingKey),
                new McpOAuthGrantStore(textStore, grantRows, codeUses), users,
                new McpOAuthFrontResource("", "", "", ""), new McpClientMetadataDocuments(url -> "", Clock.systemUTC(), ""),
                new PublicBaseUrl(BASE + "/"));
    }

    private McpOAuthServer.TokenResponse token(Map<String, String> form) {
        return server.token(form, null);
    }

    /** incident: 등록된 redirect_uri 가 하나인 client 가 authorize 에서 빼도 받아 주면서 교환에서는 invalid_grant 로 거절했다. */
    @Test
    void clientThatOmitsRedirectUriAtAuthorize_mayOmitItAtExchange_butStillCannotSendAnotherOne() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        Map<String, String> params = authorize(clientId, PkceUtil.challengeS256(verifier));
        params.remove("redirect_uri");
        Map<String, String> withoutRedirect = new LinkedHashMap<>(exchange(clientId, "x", verifier));
        withoutRedirect.remove("redirect_uri");

        String code = server.issueCode(USER, server.validateAuthorize(params), null);
        withoutRedirect.put("code", code);
        assertThat(token(withoutRedirect).accessToken()).isNotBlank();

        // 실어 보낸 redirect_uri 는 여전히 교환에서 같아야 한다.
        String sent = issue(clientId, verifier, null);
        Map<String, String> wrong = new LinkedHashMap<>(exchange(clientId, sent, verifier));
        wrong.remove("redirect_uri");
        assertThatThrownBy(() -> token(wrong)).isInstanceOf(McpOAuthServer.OAuthError.class)
                .hasMessageContaining("redirect_uri");
    }

    @Test
    void codeBecomesATokenOnce_onlyWithItsVerifierAndRedirect_andTheTokenCarriesTheAttributes() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();

        // code 만 가진 쪽이 틀린 verifier 로 먼저 불러도 code 는 소진되지 않는다 — 정상 client 의 교환이 그대로 선다.
        String code = issue(clientId, verifier, "attrs-of-kim");
        assertThatThrownBy(() -> token(exchange(clientId, code, "wrong-verifier-wrong-verifier-wrong-verifier-x")))
                .isInstanceOf(McpOAuthServer.OAuthError.class).hasMessageContaining("PKCE");

        McpOAuthServer.TokenResponse tokens = token(exchange(clientId, code, verifier));
        assertThatThrownBy(() -> token(exchange(clientId, code, verifier)))
                .isInstanceOf(McpOAuthServer.OAuthError.class).hasMessageContaining("already used");

        assertThat(server.verifyAccess(tokens.accessToken(), McpSurface.DATA)).hasValueSatisfying(access -> {
            assertThat(access).usingRecursiveComparison().ignoringFields("tokenId")
                    .isEqualTo(new McpOAuthServer.Access(USER, "attrs-of-kim"));
            assertThat(access.tokenId()).isNotBlank();
        });
    }

    @Test
    void aCodeUsedOnOneInstanceIsUsedOnAllOfThem() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        String code = issue(clientId, verifier, null);
        McpOAuthServer otherInstance = newServer();

        token(exchange(clientId, code, verifier));

        assertThatThrownBy(() -> otherInstance.token(exchange(clientId, code, verifier), null))
                .isInstanceOf(McpOAuthServer.OAuthError.class).hasMessageContaining("already used");
    }

    @Test
    void aCodeWhoseGrantFailedToSaveCanBeExchangedAgain() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        String code = issue(clientId, verifier, null);
        AtomicBoolean failNextGrantWrite = new AtomicBoolean(true);
        doAnswer(inv -> {
            if (inv.getArgument(0) == TextStoreEntityType.MCP_OAUTH_GRANT && failNextGrantWrite.getAndSet(false)) {
                throw new DataAccessResourceFailureException("connection reset");
            }
            return store.put(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3));
        }).when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());

        assertThatThrownBy(() -> token(exchange(clientId, code, verifier))).isInstanceOf(IllegalStateException.class);

        McpOAuthServer.TokenResponse tokens = token(exchange(clientId, code, verifier));
        assertThat(server.verifyAccess(tokens.accessToken(), McpSurface.DATA)).isPresent();
        assertThatThrownBy(() -> token(exchange(clientId, code, verifier)))
                .isInstanceOf(McpOAuthServer.OAuthError.class).hasMessageContaining("already used");
    }

    @Test
    void aResourceThatIsNotAUriIsAnInvalidTarget_andLeavesTheCodeUnused() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        String code = issue(clientId, verifier, null);
        Map<String, String> unparseable = new HashMap<>(exchange(clientId, code, verifier));
        unparseable.put("resource", "a b");

        assertThatThrownBy(() -> token(unparseable))
                .isInstanceOfSatisfying(McpOAuthServer.OAuthError.class,
                        e -> assertThat(e.code()).isEqualTo("invalid_target"));

        assertThat(server.verifyAccess(token(exchange(clientId, code, verifier)).accessToken(), McpSurface.DATA))
                .isPresent();
    }

    @Test
    void onlyTheTokenQuviIssuesForItselfIsFirstParty() {
        String firstParty = server.firstPartyAccess(USER, McpSurface.DATA, null);
        assertThat(server.verifyAccess(firstParty, McpSurface.DATA))
                .hasValueSatisfying(access -> assertThat(access.firstParty()).isTrue());

        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        String granted = token(exchange(clientId, issue(clientId, verifier, null), verifier)).accessToken();
        assertThat(server.verifyAccess(granted, McpSurface.DATA))
                .hasValueSatisfying(access -> assertThat(access.firstParty()).isFalse());
    }

    @Test
    void theTokenStandsOnlyOnTheResourceItWasGrantedFor() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        String access = token(exchange(clientId, issue(clientId, verifier, null), verifier)).accessToken();

        assertThat(server.verifyAccess(access, McpSurface.DATA)).isPresent();
        assertThat(server.verifyAccess(access, McpSurface.ONE)).isPresent();

        // 옛 별칭 /mcp 를 audience 로 받은 token 은 문 하나에만 선다 — 데이터 표면(chat 의 Orchestrator·Branch 를 읽는 연결)에는 서지 않는다.
        String aliasVerifier = PkceUtil.newVerifier();
        String aliasClient = register();
        Map<String, String> aliasParams = authorize(aliasClient, PkceUtil.challengeS256(aliasVerifier));
        aliasParams.put("resource", BASE + "/mcp");
        String aliasCode = server.issueCode(USER, server.validateAuthorize(aliasParams), null);
        String aliasAccess = token(exchange(aliasClient, aliasCode, aliasVerifier)).accessToken();

        assertThat(server.verifyAccess(aliasAccess, McpSurface.ONE)).isPresent();
        assertThat(server.verifyAccess(aliasAccess, McpSurface.DATA)).isEmpty();
    }

    @Test
    void aGrantMadeBeforeThePasswordChangedStandsNoLonger_andOneMadeAfterDoes() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        McpOAuthServer.TokenResponse old = token(exchange(clientId, issue(clientId, verifier, null), verifier));
        User user = users.findLive(USER).orElseThrow();

        AccountRows.changePassword(user, "new-hash", LocalDateTime.now().plusSeconds(5));

        assertThat(server.verifyAccess(old.accessToken(), McpSurface.DATA)).isEmpty();
        assertThatThrownBy(() -> token(refresh(clientId, old.refreshToken())))
                .isInstanceOf(McpOAuthServer.OAuthError.class);

        AccountRows.changePassword(user, "new-hash", LocalDateTime.now().minusSeconds(5));
        String again = PkceUtil.newVerifier();
        McpOAuthServer.TokenResponse fresh = token(exchange(clientId, issue(clientId, again, null), again));
        assertThat(server.verifyAccess(fresh.accessToken(), McpSurface.DATA)).isPresent();
        assertThat(token(refresh(clientId, fresh.refreshToken())).accessToken()).isNotBlank();
    }

    @Test
    void anApprovalGivenBeforeThePasswordChangedIsNotExchangedAfterIt() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        String code = issue(clientId, verifier, null);

        AccountRows.changePassword(users.findLive(USER).orElseThrow(), "new-hash", LocalDateTime.now().plusSeconds(5));

        assertThatThrownBy(() -> token(exchange(clientId, code, verifier)))
                .isInstanceOf(McpOAuthServer.OAuthError.class)
                .extracting(e -> ((McpOAuthServer.OAuthError) e).code()).isEqualTo("invalid_grant");
        assertThat(store.keySet()).noneMatch(k -> k.startsWith(TextStoreEntityType.MCP_OAUTH_GRANT + "|"));
    }

    @Test
    void aGrantIsAsOldAsItsApproval_notItsExchange() throws InterruptedException {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        String code = issue(clientId, verifier, null);
        long approvedBy = System.currentTimeMillis() / 1000;
        while (System.currentTimeMillis() / 1000 <= approvedBy) {
            Thread.sleep(50);
        }

        token(exchange(clientId, code, verifier));

        assertThat(new McpOAuthGrantStore(textStore, grantRows, codeUses).listFor(USER)).singleElement()
                .satisfies(grant -> assertThat(grant.createdAt()).isLessThanOrEqualTo(approvedBy));
    }

    @Test
    void aReusedRefreshTokenRevokesTheGrant_andItsAccessStopsStanding() {
        String verifier = PkceUtil.newVerifier();
        String clientId = register();
        McpOAuthServer.TokenResponse first = token(exchange(clientId, issue(clientId, verifier, null), verifier));

        McpOAuthServer.TokenResponse second = token(refresh(clientId, first.refreshToken()));
        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());

        // 앞의 refresh 가 다시 왔다 — 둘 중 하나가 훔친 것이다.
        assertThatThrownBy(() -> token(refresh(clientId, first.refreshToken())))
                .isInstanceOf(McpOAuthServer.OAuthError.class);
        assertThatThrownBy(() -> token(refresh(clientId, second.refreshToken())))
                .isInstanceOf(McpOAuthServer.OAuthError.class);
        assertThat(store.keySet()).noneMatch(k -> k.startsWith(TextStoreEntityType.MCP_OAUTH_GRANT + "|"));
    }

    @Test
    void onlyRegisteredUsersCanAuthorize() {
        String clientId = register();
        McpOAuthServer.AuthorizeRequest request = server.validateAuthorize(authorize(clientId,
                PkceUtil.challengeS256(PkceUtil.newVerifier())));

        assertThatThrownBy(() -> server.issueCode("virtual-guest", request, null))
                .isInstanceOf(McpOAuthServer.OAuthError.class);
    }

    @Test
    void anotherLoopbackPortIsTheSameRedirect_butAnotherHostIsNot() {
        assertThat(McpOAuthServer.redirectMatches("http://127.0.0.1:50211/callback", List.of(REDIRECT))).isTrue();
        assertThat(McpOAuthServer.redirectMatches("http://evil.example:33418/callback", List.of(REDIRECT))).isFalse();
    }

    @Test
    void registrationTakesOnlyHttps_loopbackHttp_orAnAppScheme() {
        for (String ok : List.of("https://app.example.com/callback", REDIRECT, "http://localhost/callback",
                "http://[::1]:8080/callback", "com.example.app:/oauth", "cursor://example.mcp/oauth/callback")) {
            assertThat(server.register(Map.of("redirect_uris", List.of(ok)))).containsKey("client_id");
        }
        for (String bad : List.of("http://attacker.example/cb", "file:///etc/passwd", "blob:https://a.example/x",
                "vbscript:msgbox", "ftp://a.example/x", "javascript:alert(1)", "data:text/html,x",
                "https://app.example.com/cb#frag", "https:/no-host", "/relative",
                "https://app.example.com/" + "a".repeat(McpOAuthServer.MAX_REDIRECT_URI_CHARS))) {
            assertThatThrownBy(() -> server.register(Map.of("redirect_uris", List.of(REDIRECT, bad))))
                    .as(bad).isInstanceOf(McpOAuthServer.OAuthError.class)
                    .extracting(e -> ((McpOAuthServer.OAuthError) e).code()).isEqualTo("invalid_redirect_uri");
        }
    }

    @Test
    void registrationTakesAtMostAsManyRedirectsAsAMetadataDocument() {
        int max = McpClientMetadataDocuments.MAX_REDIRECT_URIS;
        List<String> atMax = IntStream.range(0, max).mapToObj(i -> "https://app.example.com/cb" + i).toList();
        assertThat(server.register(Map.of("redirect_uris", atMax))).containsKey("client_id");

        List<String> overMax = IntStream.rangeClosed(0, max).mapToObj(i -> "https://app.example.com/cb" + i).toList();
        assertThatThrownBy(() -> server.register(Map.of("redirect_uris", overMax)))
                .isInstanceOf(McpOAuthServer.OAuthError.class)
                .extracting(e -> ((McpOAuthServer.OAuthError) e).code()).isEqualTo("invalid_redirect_uri");
    }

    private String register() {
        return (String) server.register(Map.of("client_name", "Claude Code", "redirect_uris", List.of(REDIRECT)))
                .get("client_id");
    }

    private String issue(String clientId, String verifier, String attributes) {
        McpOAuthServer.AuthorizeRequest request = server.validateAuthorize(
                authorize(clientId, PkceUtil.challengeS256(verifier)));
        return server.issueCode(USER, request, attributes);
    }

    private static Map<String, String> authorize(String clientId, String challenge) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", REDIRECT);
        params.put("code_challenge", challenge);
        params.put("code_challenge_method", "S256");
        params.put("resource", BASE + "/mcp/data");
        params.put("state", "s");
        return params;
    }

    private static Map<String, String> exchange(String clientId, String code, String verifier) {
        return Map.of("grant_type", "authorization_code", "client_id", clientId, "code", code,
                "redirect_uri", REDIRECT, "code_verifier", verifier);
    }

    private static Map<String, String> refresh(String clientId, String refreshToken) {
        return Map.of("grant_type", "refresh_token", "client_id", clientId, "refresh_token", refreshToken);
    }

    private static String key(Object type, Object entityId, Object field) {
        return type + "|" + entityId + "|" + field;
    }
}
