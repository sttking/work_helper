package com.daquv.quviagent.mcp.oauth;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.http.ResponseCookie;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.OAuthClientUnnamed;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 이 quring 이 MCP 서버의 OAuth 2.1 client 다 — 사람마다, 서버마다. 서버의 Protected Resource Metadata 와 그 인가 서버의 metadata 를
 * 찾고, client 로 서고(인가 서버가 Client ID Metadata Document 를 받으면 이 quring 의 문서 주소로, 아니면 Dynamic Client
 * Registration 으로), 그 사람의 브라우저에서 authorization code + PKCE S256 + {@code resource} 로 동의를 받아 grant 를 둔다. 그 뒤로는
 * access token 을 쓰다가 1분 안에 만료되면 refresh 한다.
 *
 * <p>불변식: grant 의 주인은 동의 주소가 싣고 간 대기 줄의 사람뿐이다 — 그 주소를 연 브라우저의 로그인이 아니다. 인가 서버에서 돌아온
 * callback 은 그 주소를 연 브라우저(그 state 의 cookie)에서 온 것만 받는다.
 */
@Slf4j
public class McpOAuthService implements AccountDeletions {

    static final String PATH = "/api/mcp-oauth";
    static final String AUTHORIZE_PATH = PATH + "/authorize";
    static final String CALLBACK_PATH = PATH + "/callback";
    static final String CLIENT_PATH = PATH + "/client";
    /** authorize 를 연 브라우저에 심는 cookie 이름의 접두 — 뒤에 서버 주소의 짧은 hash 가 붙는다. quring-web 이 이 접두만 넘긴다. */
    public static final String BROWSER_COOKIE_PREFIX = "quvi_mcp_oauth_";
    static final long AUTH_STATE_TTL_MIN = 10;
    // 사람이 안내 링크를 누를 때까지의 여유.
    public static final long CONSENT_TICKET_TTL_MIN = 15;
    static final String TICKET_PURPOSE = "mcp-consent";
    private static final String BROWSER_BINDING_PURPOSE = "mcp-oauth-browser-binding";
    private static final String CONNECTION_REF_PURPOSE = "mcp-connection-ref";
    // access token 이 이만큼 남았으면 refresh 한다 — 보내는 사이 만료되지 않게.
    private static final long RENEW_BEFORE_SECONDS = 60;
    private static final int MAX_SERVER_CHARS = 512;
    // Audit Log 의 target — 사람 없이 도는 일이 grant 가 없어 그 사람의 이름으로 부르지 못한 것.
    private static final String REFRESH_DOOR = "mcp-client";
    private static final String CONNECT = "connect";
    private static final String DISCONNECT = "disconnect";
    private static final String REFUSED = "refused";
    // 어느 등록에도 없는 서버의 자리 — 주소는 싣지 않는다. 등록부의 이름에는 _ 가 없고 사람이 등록한 이름은 my_ 로 시작해 겹치지 않는다.
    private static final String NOT_REGISTERED = "not_registered";

    private final QuringMcpClientGrantRepository grants;
    private final QuringMcpClientAuthRepository auths;
    private final OAuthDiscovery discovery;
    private final OAuthTokenClient tokenClient;
    private final AtRestCipher cipher;
    private final SignedPayloads signed;
    private final DeploymentSecrets secrets;
    private final Accounts accounts;
    private final AccountAudit audit;
    private final TransactionTemplate tx;
    private final RefreshTurns turns;
    private final String base;
    private final Clock clock;
    private final Supplier<String> clientName;
    private volatile OAuthClientRegistration.Lookup preRegistered = OAuthClientRegistration.Lookup.NONE;

    // 등록부가 그 주소에 붙인 이름 — 기록이 서버를 이 이름으로 부른다.
    private volatile Function<String, Optional<String>> registeredName = url -> Optional.empty();

    // 사람과 서버 주소 → 그 사람이 자기 것으로 등록한 서버의 이름(my_ 가 붙은 것).
    private volatile BiFunction<String, String, Optional<String>> personalName = (person, server) -> Optional.empty();

    private volatile PcRoute.Source pcRoutes;

    void pcRoutes(PcRoute.Source pcRoutes) {
        this.pcRoutes = pcRoutes;
    }

    // 사람과 서버 주소 → 사람이 자기 것으로 등록한 서버로 가는 길. 등록부의 서버면 null 이다.
    private volatile BiFunction<String, String, PcRoute> personalRoutes = (person, server) -> null;

    public void setPersonalRoutes(BiFunction<String, String, PcRoute> personalRoutes) {
        this.personalRoutes = personalRoutes;
    }

    public void setPreRegistered(OAuthClientRegistration.Lookup lookup) {
        this.preRegistered = lookup == null ? OAuthClientRegistration.Lookup.NONE : lookup;
    }

    public void setRegisteredName(Function<String, Optional<String>> registeredName) {
        this.registeredName = registeredName;
    }

    public void setPersonalName(BiFunction<String, String, Optional<String>> personalName) {
        this.personalName = personalName;
    }

    /** @param listed 서버의 식별자 → 그 주소 칸에 적은 서버 모두 */
    public void setListedServers(Function<String, List<URI>> listed) {
        discovery.listedServers(listed);
    }

    // Dynamic Client Registration 으로 받은 client id — 인가 서버마다. 받은 grant 는 자기 client id 를 쥐므로 다시 등록해도 깨지지 않는다.
    private final Map<String, String> registered = new ConcurrentHashMap<>();

    /**
     * @param publicBase 이 quring 의 공개 주소 — 인가 서버와 브라우저가 callback·client 문서를 여는 곳
     * @param clientName 인가 서버의 동의 화면에 서는 이름
     */
    McpOAuthService(QuringMcpClientGrantRepository grants, QuringMcpClientAuthRepository auths,
                    OAuthDiscovery discovery, OAuthTokenClient tokenClient, AtRestCipher cipher, SignedPayloads signed,
                    DeploymentSecrets secrets, Accounts accounts, AccountAudit audit, PlatformTransactionManager txm,
                    RefreshTurns turns, String publicBase, Clock clock, Supplier<String> clientName) {
        this.grants = grants;
        this.auths = auths;
        this.discovery = discovery;
        this.tokenClient = tokenClient;
        this.cipher = cipher;
        this.signed = signed;
        this.secrets = secrets;
        this.accounts = accounts;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.turns = turns;
        this.base = publicBase.endsWith("/") ? publicBase.substring(0, publicBase.length() - 1) : publicBase;
        this.clock = clock;
        this.clientName = clientName;
    }

    // ===== 토큰 =====

    public String token(String person, URI server) {
        String url = serverUrl(server);
        return accessToken(person, url)
                .orElseThrow(() -> consentRequired(person, url));
    }

    /**
     * 서버가 401 로 거절한 {@code sent} 대신 쓸 token — 보낸 token 이 아직 그 grant 의 것이면 만료 전이어도 refresh 로 새로 받고,
     * refresh 가 거절되거나 refresh token 이 없으면 grant 를 지우고 동의를 요구한다.
     *
     * @throws McpConsentRequired grant 가 죽었다 — 글에 동의 주소가 있다
     */
    public String rejected(String person, URI server, String sent) {
        String url = serverUrl(server);
        return accessToken(person, url, sent)
                .orElseThrow(() -> consentRequired(person, url));
    }

    /**
     * 그 사람의 그 서버 access token — 1분 안에 만료되면 refresh 한다. grant 가 없거나 죽었으면 비어 있다(부르는 쪽이 동의를 묻는다).
     *
     * <p>refresh 의 거절은 일시 실패가 아니라 grant 의 죽음이다 — 남기면 동의 안내가 영영 나가지 않고 호출마다 죽은 토큰으로 인가
     * 서버를 두드린다.
     */
    // 트랜잭션으로 감싸지 않는다 — 인가 서버 왕복이 트랜잭션 안에 들면 인가 서버가 멈춘 동안 만료를 맞은 호출마다 DB connection 을
    // 하나씩 쥔다. 읽기와 쓰기만 각자 짧은 트랜잭션이다.
    Optional<String> accessToken(String person, String server) {
        return accessToken(person, server, null);
    }

    // refused 는 서버가 401 로 거절한 access token — 만료 전이어도 그 token 이 아직 이 grant 의 것이면 죽은 것으로 본다. 그새 다른 호출이
    // 새로 받아 둔 grant 는 거절된 적이 없으니 그대로 쓴다.
    private Optional<String> accessToken(String person, String server, String refused) {
        String actor = requireActor(person);
        Optional<QuringMcpClientGrant> found = grants.findByUserIdAndServerUrl(actor, server);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> live = live(found.get(), refused);
        if (live.isPresent()) {
            return live;
        }
        if (!refreshable(found.get())) {
            return withoutRefresh(found.get(), refused);
        }
        // 다시 받는 것은 그 사람의 지금 계정으로만 — 그새 쓸 수 없게 된 계정은 그 이름으로 더 부르지 않는다.
        if (accounts.usable(actor).isEmpty()) {
            audit.record(actor, AuditEntry.Action.TOKEN_REFUSED, REFRESH_DOOR, AuthRejected.ACCOUNT_UNAVAILABLE);
            throw new McpClientException("계정을 쓸 수 없어 MCP 서버의 토큰을 다시 받지 않음");
        }
        OAuthEndpoints ep = discovery.resolve(server);
        try (RefreshTurns.Turn turn = turns.take(actor, server)) {
            return refreshInTurn(actor, server, refused, ep);
        }
    }

    private Optional<String> refreshInTurn(String actor, String server, String refused, OAuthEndpoints ep) {
        // 기다리는 사이 앞선 호출이 새로 받았거나 지웠다 — 차례 앞에서 읽은 grant 로 보내면 이미 쓴 refresh token 이 나간다.
        Optional<QuringMcpClientGrant> found = grants.findByUserIdAndServerUrl(actor, server);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        QuringMcpClientGrant grant = found.get();
        Optional<String> live = live(grant, refused);
        if (live.isPresent()) {
            return live;
        }
        if (!refreshable(grant)) {
            return withoutRefresh(grant, refused);
        }
        String sent = grant.getRefreshToken();
        OAuthTokenResponse tok;
        try {
            String clientSecret = preRegistered.find(server).map(OAuthClientRegistration::clientSecret).orElse(null);
            tok = tokenClient.refresh(ep.tokenEndpoint(), grant.getClientId(), clientSecret, cipher.open(sent), server);
        } catch (OAuthGrantRejectedException rejected) {
            // 일시 장애(5xx·타임아웃)는 이 타입으로 오지 않는다 — 그때 지우면 인가 서버가 한 번 흔들릴 때 모두가 다시 동의해야 한다.
            log.warn("MCP refresh 거절 — grant 폐기 후 재인증 요구 (user={}, server={}, status={}, error={})", actor, server,
                    rejected.statusCode(), rejected.error());
            // 기다리는 사이 사람이 다시 동의했으면 그 grant 는 살아 있다 — 보낸 refresh 그대로일 때만 지운다.
            Integer gone = tx.execute(status -> grants.deleteRejected(grant.getGrantId(), sent));
            recordRefused(actor, server, gone);
            return grants.findByUserIdAndServerUrl(actor, server).filter(this::fresh)
                    .map(g -> cipher.open(g.getAccessToken()));
        }
        LocalDateTime now = now();
        String refresh = tok.refreshToken() != null && !tok.refreshToken().isBlank() ? cipher.seal(tok.refreshToken())
                : cipher.reseal(sent);
        Integer stored = tx.execute(status -> grants.refreshed(grant.getGrantId(), sent, cipher.seal(tok.accessToken()),
                now.plusSeconds(tok.expiresIn()), refresh, tok.scope() != null ? tok.scope() : grant.getScopes(), now));
        if (stored != null && stored == 1) {
            return Optional.of(tok.accessToken());
        }
        // 그 사이 사람이 다시 동의했거나 연결이 지워졌다 — 지워진 grant 를 되살리지 않는다.
        return grants.findByUserIdAndServerUrl(actor, server).filter(this::fresh).map(g -> cipher.open(g.getAccessToken()));
    }

    private boolean dead(QuringMcpClientGrant grant, String refused) {
        return refused != null && grant.getAccessToken() != null
                && refused.equals(cipher.open(grant.getAccessToken()));
    }

    private Optional<String> live(QuringMcpClientGrant grant, String refused) {
        return fresh(grant) && !dead(grant, refused) ? Optional.of(cipher.open(grant.getAccessToken()))
                : Optional.empty();
    }

    private static boolean refreshable(QuringMcpClientGrant grant) {
        return grant.getRefreshToken() != null && !grant.getRefreshToken().isBlank();
    }

    private Optional<String> withoutRefresh(QuringMcpClientGrant grant, String refused) {
        if (!dead(grant, refused)) {
            return Optional.empty();
        }
        log.warn("MCP 서버가 access token 을 거절했고 refresh token 이 없다 — grant 폐기 후 재인증 요구 (user={}, server={})",
                grant.getUserId(), grant.getServerUrl());
        Integer gone = tx.execute(status -> grants.deleteRejectedAccess(grant.getGrantId(), grant.getAccessToken()));
        recordRefused(grant.getUserId(), grant.getServerUrl(), gone);
        return grants.findByUserIdAndServerUrl(grant.getUserId(), grant.getServerUrl()).filter(this::fresh)
                .map(g -> cipher.open(g.getAccessToken()));
    }

    private boolean fresh(QuringMcpClientGrant grant) {
        return grant.getAccessToken() != null && grant.getAccessExpiresAt() != null
                && grant.getAccessExpiresAt().isAfter(now().plusSeconds(RENEW_BEFORE_SECONDS));
    }

    // ===== 동의 =====

    /**
     * 그 사람이 동의를 시작할 이 quring 의 주소. 동의를 물은 때 이미 아는 사람을 대기 줄에 두고, 주소에는 그 줄을 가리키는 서명된
     * 표만 싣는다 — 브라우저의 로그인으로 사람을 정하지 않는다.
     */
    // 주소는 답으로 대화 기록에 남고 대화에는 사람이 여럿일 수 있다 — 대기 줄이 없으면 기록을 본 누구나 몇 번이고 열어 자기 인가 서버
    // 계정을 이 사람의 grant 로 묶는다. 줄을 지운 쪽만 지나가게 해 한 번만 쓰인다.
    String consentUrl(String person, String server) {
        return consentUrl(requireActor(person), server, sessionOnRoute());
    }

    // 주소는 나중에 만들어질 수 있다 — 길은 거절된 그 요청의 것을 지금 적어 둔다.
    private McpConsentRequired consentRequired(String person, String server) {
        String actor = requireActor(person);
        String sessionId = sessionOnRoute();
        return new McpConsentRequired(nameOf(server), () -> consentUrl(actor, server, sessionId));
    }

    private static String sessionOnRoute() {
        PcRoute route = PcRoute.current();
        return route == null ? null : route.sessionId();
    }

    private String consentUrl(String actor, String server, String sessionId) {
        requireClient(actor, server, sessionId);
        String handle = QuringMcpClientAuth.TICKET_PREFIX + PkceUtil.newState();
        LocalDateTime now = now();
        tx.executeWithoutResult(status -> auths.save(new QuringMcpClientAuth(handle, actor, server, null, null, sessionId, now,
                now.plusMinutes(CONSENT_TICKET_TTL_MIN))));
        log.info("MCP consent ticket 발급 (user={}, server={})", actor, server);
        String ticket = signed.sign(TICKET_PURPOSE, JsonMappers.DEFAULT.createObjectNode().put("h", handle)
                .put("s", server).put("c", connectionRef(actor, server)).put("iat", clock.millis() / 1000),
                CONSENT_TICKET_TTL_MIN * 60);
        return base + AUTHORIZE_PATH + "?ticket=" + enc(ticket);
    }

    // 인가 서버를 지금 읽지 못한 것은 막지 않는다 — 사람이 주소를 열 때는 닿을 수 있다. 사람이 자기 것으로 등록한 서버는 등록할 때 이미 보았다.
    private void requireClient(String actor, String server, String sessionId) {
        if (personalRoutes.apply(actor, server) != null || namedClient(server).isPresent()) {
            return;
        }
        OAuthEndpoints ep;
        try (PcRoute.Scope scope = PcRoute.along(routeOf(sessionId, actor, server))) {
            ep = discovery.resolve(server);
        } catch (McpClientException e) {
            log.info("MCP consent: 인가 서버를 미리 읽지 못해 동의 주소를 그대로 낸다 (server={}): {}", server, e.getMessage());
            return;
        }
        if (!takesUnnamedClient(ep)) {
            log.warn("MCP consent: 등록이 client 를 대지 않아 동의를 시작할 수 없다 (server={}, issuer={})", server, ep.issuer());
            throw new OAuthClientUnnamed(nameOf(server));
        }
    }

    /**
     * 동의 주소가 가리킨 사람과 서버.
     *
     * @param sessionId 동의를 물은 대화 — PC 를 거쳐야 닿는 서버가 아니면 null
     * @param handle    쓴 표 — 이 동의의 왕복이 어느 표에서 났는지 state 가 물려받는다
     */
    record Consent(String person, String server, String sessionId, String handle) {
    }

    private PcRoute routeOf(String sessionId, String person, String server) {
        PcRoute personal = personalRoutes.apply(person, server);
        if (personal != null) {
            return personal;
        }
        return sessionId == null || pcRoutes == null ? null : pcRoutes.of(sessionId, person);
    }

    /**
     * 동의 표를 쓰고 그 사람과 서버를 돌려준다 — 한 번만 풀린다.
     *
     * @throws McpClientException 서명이 틀렸거나, 지났거나, 이미 쓰였다
     */
    Consent resolveTicket(String ticket) {
        JsonNode body = signed.verify(TICKET_PURPOSE, ticket)
                .orElseThrow(() -> new McpClientException("유효하지 않거나 만료된 consent ticket"));
        String handle = body.path("h").asText("");
        String server = body.path("s").asText("");
        Optional<QuringMcpClientAuth> pending = handle.startsWith(QuringMcpClientAuth.TICKET_PREFIX)
                ? auths.findById(handle) : Optional.empty();
        if (pending.isEmpty() || !pending.get().getServerUrl().equals(server)) {
            throw new McpClientException("이미 사용되었거나 만료된 consent ticket — 다시 시도하세요");
        }
        Integer consumed = tx.execute(status -> auths.consume(handle));
        if (consumed == null || consumed != 1 || pending.get().getExpiresAt().isBefore(now())) {
            throw new McpClientException("이미 사용되었거나 만료된 consent ticket — 다시 시도하세요");
        }
        return new Consent(requireActor(pending.get().getUserId()), server, pending.get().getSessionId(), handle);
    }

    /**
     * 이미 연 표를 같은 브라우저가 다시 열었다 — 아직 끝나지 않은 그 왕복으로 다시 보낸다. state 를 새로 만들지 않아, 먼저 연 창과 나중에 연 창
     * 어느 쪽에서 끝내도 된다. 다른 브라우저이거나, 끝났거나, 지났으면 비어 있다.
     *
     * @throws PcRouteUnavailable {@link #startAuthorization} 과 같다
     */
    Optional<AuthorizationStart> resume(String ticket, Map<String, String> browserCookies) {
        JsonNode body = signed.verify(TICKET_PURPOSE, ticket).orElse(null);
        if (body == null) {
            return Optional.empty();
        }
        String sent = browserCookies.get(cookieName(body.path("s").asText("")));
        if (sent == null) {
            return Optional.empty();
        }
        Optional<QuringMcpClientAuth> open = auths.findByStateStartingWith(statePrefix(body.path("h").asText("")))
                .stream().filter(a -> !a.getExpiresAt().isBefore(now()) && sameBinding(sent, a.getState())).findFirst();
        if (open.isEmpty()) {
            return Optional.empty();
        }
        QuringMcpClientAuth auth = open.get();
        try (PcRoute.Scope scope = PcRoute.along(routeOf(auth.getSessionId(), auth.getUserId(), auth.getServerUrl()))) {
            return Optional.of(start(discovery.resolve(auth.getServerUrl()), auth.getServerUrl(), auth.getClientId(),
                    auth.getState(), cipher.open(auth.getCodeVerifier()), auth.getUserId()));
        }
    }

    private static String statePrefix(String handle) {
        return sha256Hex(handle).substring(0, 16) + "-";
    }

    /**
     * 인가 서버의 authorize 로 보낼 주소와, 그 답에 실을 {@code Set-Cookie} 값.
     *
     * @param personal 사람이 자기 것으로 등록한 서버의 것 — 관리자가 보지 않은 곳이라 어디로 가는지 보이고 사람이 눌러 간다
     */
    record AuthorizationStart(String authorizeUrl, String browserCookie, boolean personal) {
    }

    /** @throws PcRouteUnavailable 동의를 물은 대화의 PC 를 거쳐 지금 갈 수 없다 — 글은 사람에게 보여도 된다 */
    AuthorizationStart startAuthorization(Consent consent) {
        try (PcRoute.Scope scope = PcRoute.along(routeOf(consent.sessionId(), consent.person(), consent.server()))) {
            return authorizationOf(consent);
        }
    }

    private AuthorizationStart authorizationOf(Consent consent) {
        String actor = requireActor(consent.person());
        String server = consent.server();
        OAuthEndpoints ep = discovery.resolve(server);
        String clientId = namedClient(server).orElseGet(() -> clientIdFor(ep, server));
        String verifier = PkceUtil.newVerifier();
        String state = statePrefix(consent.handle()) + PkceUtil.newState();
        LocalDateTime now = now();
        tx.executeWithoutResult(status -> {
            // state 는 callback 에서만 지워진다 — 버려지거나 인가 서버에서 거절된 동의의 줄은 여기서 걷는다.
            auths.deleteExpired(now);
            auths.save(new QuringMcpClientAuth(state, actor, server, clientId, cipher.seal(verifier),
                    consent.sessionId(), now,
                    now.plusMinutes(AUTH_STATE_TTL_MIN)));
        });
        log.info("MCP OAuth authorize 시작 (user={}, server={})", actor, server);
        return start(ep, server, clientId, state, verifier, actor);
    }

    private AuthorizationStart start(OAuthEndpoints ep, String server, String clientId, String state, String verifier,
                                     String person) {
        OAuthClientRegistration reg = preRegistered.find(server).orElse(null);
        String url = ep.authorizationEndpoint() + (ep.authorizationEndpoint().contains("?") ? "&" : "?")
                + "response_type=code"
                + "&client_id=" + enc(clientId)
                + "&redirect_uri=" + enc(callbackUrl())
                + "&state=" + enc(state)
                + "&code_challenge=" + enc(PkceUtil.challengeS256(verifier))
                + "&code_challenge_method=S256"
                + "&resource=" + enc(server)
                // 미리 등록한 client 의 scope 만 청한다 — 스스로 된 client 는 scope 없이 동의받는다(PID-I5).
                + (reg != null && reg.scope() != null && !reg.scope().isBlank() ? "&scope=" + enc(reg.scope()) : "");
        return new AuthorizationStart(url, browserCookie(server, state), personalRoutes.apply(person, server) != null);
    }

    /**
     * callback — state 를 쓰고, 그 브라우저인지 보고, code 를 바꿔 grant 를 둔다.
     *
     * @throws PcRouteUnavailable {@link #startAuthorization} 과 같다
     * @param browserCookies callback 요청에 실려 온 cookie(이름 → 값). 비어 있으면 거절이다
     * @return 사람에게 보일 서버의 이름
     */
    // 트랜잭션으로 감싸지 않는다 — state 를 쓴 것이 뒤의 실패와 함께 되돌려지면 실패한 state 가 만료까지 다시 쓰인다.
    String completeCallback(String state, String code, Map<String, String> browserCookies) {
        // 대기 줄은 인가 서버가 돌려준 state 가 아니다 — callback 으로 쓰이게 두지 않는다.
        if (state.startsWith(QuringMcpClientAuth.TICKET_PREFIX)) {
            throw new McpClientException("알 수 없는/만료된 state");
        }
        QuringMcpClientAuth auth = auths.findById(state)
                .orElseThrow(() -> new McpClientException("알 수 없는/만료된 state"));
        Integer consumed = tx.execute(status -> auths.consume(state));
        if (consumed == null || consumed != 1) {
            throw new McpClientException("알 수 없는/만료된 state");
        }
        if (auth.getExpiresAt().isBefore(now())) {
            throw new McpClientException("만료된 인증 요청 — 다시 시도하세요");
        }
        // state 를 먼저 쓴 뒤 거절한다 — 남의 브라우저로 흘러간 state 는 그 자리에서 죽는다.
        String sentBinding = browserCookies.get(cookieName(auth.getServerUrl()));
        if (sentBinding == null || !sameBinding(sentBinding, state)) {
            throw new McpClientException("인증을 시작한 브라우저에서 돌아온 callback 이 아님 (user=" + auth.getUserId()
                    + ", cookie " + (sentBinding == null ? "없음" : "불일치") + ")");
        }
        String actor = requireActor(auth.getUserId());
        String server = auth.getServerUrl();
        String clientSecret = preRegistered.find(server).map(OAuthClientRegistration::clientSecret).orElse(null);
        OAuthTokenResponse tok;
        try (PcRoute.Scope scope = PcRoute.along(routeOf(auth.getSessionId(), actor, server))) {
            tok = tokenClient.exchangeCode(discovery.resolve(server).tokenEndpoint(), auth.getClientId(), clientSecret,
                    code, cipher.open(auth.getCodeVerifier()), callbackUrl(), server);
        }
        tx.executeWithoutResult(status -> upsertGrant(actor, server, auth.getClientId(), tok));
        log.info("MCP OAuth grant 저장 (user={}, server={})", actor, server);
        record(actor, nameInRecord(actor, server), CONNECT);
        return nameOf(server);
    }

    private void upsertGrant(String person, String server, String clientId, OAuthTokenResponse tok) {
        LocalDateTime now = now();
        String access = cipher.seal(tok.accessToken());
        String refresh = tok.refreshToken() == null || tok.refreshToken().isBlank() ? null
                : cipher.seal(tok.refreshToken());
        LocalDateTime expiresAt = now.plusSeconds(tok.expiresIn());
        Optional<QuringMcpClientGrant> existing = grants.findByUserIdAndServerUrl(person, server);
        if (existing.isPresent()) {
            grants.replaced(existing.get().getGrantId(), clientId, access, expiresAt, refresh, tok.scope(), now);
            return;
        }
        grants.save(new QuringMcpClientGrant(UUID.randomUUID().toString(), person, server, clientId, access, expiresAt,
                refresh, tok.scope(), now));
    }

    // ===== client =====

    // 인가 서버가 문서 주소를 client id 로 받으면 그것이 client 다 — 등록이 필요 없다. 문서 주소는 https 여야 한다(그 규격).
    private String clientIdFor(OAuthEndpoints ep, String server) {
        if (!takesUnnamedClient(ep)) {
            throw new OAuthClientUnnamed(nameOf(server));
        }
        if (takesClientDocument(ep)) {
            return clientMetadataUrl();
        }
        String known = registered.get(ep.issuer());
        if (known != null) {
            return known;
        }
        String clientId = tokenClient.register(ep.registrationEndpoint(), registration());
        log.info("MCP OAuth client 등록 (issuer={})", ep.issuer());
        String raced = registered.putIfAbsent(ep.issuer(), clientId);
        return raced != null ? raced : clientId;
    }

    private Optional<String> namedClient(String server) {
        return preRegistered.find(server).map(OAuthClientRegistration::clientId).filter(id -> !id.isBlank());
    }

    private boolean takesClientDocument(OAuthEndpoints ep) {
        return ep.metadataDocuments() && OAuthDiscovery.isHttps(clientMetadataUrl());
    }

    private boolean takesUnnamedClient(OAuthEndpoints ep) {
        return takesClientDocument(ep) || ep.registrationEndpoint() != null;
    }

    private Map<String, Object> registration() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("client_name", clientName.get());
        metadata.put("redirect_uris", List.of(callbackUrl()));
        metadata.put("grant_types", List.of("authorization_code", "refresh_token"));
        metadata.put("response_types", List.of("code"));
        metadata.put("token_endpoint_auth_method", "none");
        return metadata;
    }

    /** 이 quring 의 Client ID Metadata Document — 그 주소가 client id 다. */
    Map<String, Object> clientMetadata() {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("client_id", clientMetadataUrl());
        document.putAll(registration());
        return document;
    }

    String clientMetadataUrl() {
        return base + CLIENT_PATH;
    }

    /** 인가 서버가 허용해야 하는 돌아올 주소. */
    String callbackUrl() {
        return base + CALLBACK_PATH;
    }

    // ===== 브라우저 묶음 =====

    // state 만으로는 누구의 브라우저에서 돌아왔는지 모른다 — 302 를 따라가지 않고 인가 서버 주소만 떼어 동료에게 건네면 동료의 동의가
    // 이 사람의 grant 로 남는다. 그 주소를 연 브라우저엔 이 cookie 가 없어 callback 이 거절된다. 값은 state 에서 뜨므로 따로 두지
    // 않는다. Path 를 주지 않는다 — 브라우저가 연 주소의 디렉토리가 기본 path 가 되어 callback 에 실린다.
    private String browserCookie(String server, String state) {
        return ResponseCookie.from(cookieName(server), browserBinding(state))
                .httpOnly(true)
                .secure(base.startsWith("https://"))
                .sameSite("Lax")
                .maxAge(Duration.ofMinutes(AUTH_STATE_TTL_MIN))
                .build()
                .toString();
    }

    static String cookieName(String server) {
        return BROWSER_COOKIE_PREFIX + sha256Hex(server).substring(0, 16);
    }

    private boolean sameBinding(String sent, String state) {
        return MessageDigest.isEqual(sent.getBytes(StandardCharsets.UTF_8),
                browserBinding(state).getBytes(StandardCharsets.UTF_8));
    }

    String browserBinding(String state) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(DeploymentSecrets.hmac(
                secrets.derive(DeploymentSecrets.MAC_ROOT, BROWSER_BINDING_PURPOSE),
                state.getBytes(StandardCharsets.UTF_8)));
    }

    // ===== 사람이 보는 자기 연결 =====

    /**
     * 그 사람이 그 서버에 준 grant.
     *
     * @param account 서버의 access token 이 {@code sub} 로 말하는 계정 — 말하지 않으면(JWT 가 아니면) null
     */
    public record Connection(String account) {
    }

    public Optional<Connection> connection(String person, URI server) {
        return grants.findByUserIdAndServerUrl(requireActor(person), serverUrl(server))
                .map(g -> new Connection(accountIn(g.getAccessToken())));
    }

    /**
     * 그 사람이 그 서버에 마지막으로 동의한 때(UTC) — 다시 묻지 않고 부를 수 있는 grant 가 있을 때만. 인가 서버에 묻지 않으므로 그쪽이
     * 거둔 grant 는 다음 호출이 거절될 때까지 있는 것으로 읽힌다.
     */
    public Optional<LocalDateTime> connectedAt(String person, URI server) {
        return grants.findByUserIdAndServerUrl(requireActor(person), serverUrl(server))
                .filter(g -> refreshable(g) || fresh(g)).map(QuringMcpClientGrant::getCreatedAt);
    }

    /**
     * 동의 주소의 표와 그 사람의 연결 목록을 잇는 값 — 본문이 가려지지 않는 표에 사람을 드러내지 않고, 남의 표는 제 목록의 어느 것과도
     * 맞지 않는다. 아무것도 열지 않는다.
     */
    public String connectionRef(String person, URI server) {
        return connectionRef(requireActor(person), serverUrl(server));
    }

    private String connectionRef(String actor, String server) {
        byte[] mac = DeploymentSecrets.hmac(secrets.derive(DeploymentSecrets.MAC_ROOT, CONNECTION_REF_PURPOSE),
                (actor.length() + ":" + actor + server).getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac);
    }

    /**
     * 새로 동의할 주소 — 끝까지 가면 지금 grant 를 갈고, 그 전까지는 지금 것이 그대로 산다.
     *
     * @throws OAuthClientUnnamed 등록이 client 를 대지 않아 동의를 시작할 수 없다 — 글은 사람에게 보여도 된다
     */
    public String reconnect(String person, URI server) {
        return consentUrl(person, serverUrl(server));
    }

    /**
     * 그 사람의 그 서버 grant 를 지운다. 서버가 이미 준 토큰을 거두지는 않는다 — quring 이 더는 쥐지 않을 뿐이다.
     *
     * @return 지울 것이 있었는가
     */
    public boolean disconnect(String person, URI server) {
        return disconnect(person, person, server);
    }

    /** @param by 끊은 사람 — 그 사람 자신이거나 사람을 관리하는 사람. 줄의 행위자이고, 남이 끊었으면 줄이 누구의 것인지도 든다 */
    public boolean disconnect(String by, String person, URI server) {
        return disconnect(by, person, server, nameInRecord(requireActor(person), serverUrl(server)));
    }

    /** @param name 기록에 설 서버의 이름 — 등록을 이미 지워 주소로는 이름을 찾을 수 없을 때 준다 */
    public boolean disconnect(String by, String person, URI server, String name) {
        String whose = requireActor(person);
        String url = serverUrl(server);
        Integer gone = tx.execute(status -> grants.deleteByUserIdAndServerUrl(whose, url));
        if (gone == null || gone == 0) {
            return false;
        }
        record(by, name, by.equals(whose) ? DISCONNECT : DISCONNECT + ":" + whose);
        return true;
    }

    // 여러 프로세스가 같은 거절을 받아도 지운 하나만 남긴다.
    private void recordRefused(String person, String server, Integer gone) {
        if (gone != null && gone > 0) {
            record(person, nameInRecord(person, server), REFUSED);
        }
    }

    private void record(String by, String name, String what) {
        audit.record(by, AuditEntry.Action.MCP_CONNECTION_CHANGED, "mcp-server:" + name, what);
    }

    private String nameInRecord(String whose, String server) {
        return registeredName.apply(server).or(() -> personalName.apply(whose, server)).orElse(NOT_REGISTERED);
    }

    // 사람에게 보일 이름일 뿐이다 — 서명을 보지 않으니 아무 판정에도 쓰지 않는다.
    private String accountIn(String sealedAccess) {
        if (sealedAccess == null) {
            return null;
        }
        String[] parts = cipher.open(sealedAccess).split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            String sub = JsonMappers.DEFAULT.readTree(Base64.getUrlDecoder().decode(parts[1])).path("sub").asText("");
            return sub.isBlank() ? null : sub;
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    // ===== 정리 =====

    // grant 는 그 사람의 이름으로 부를 토큰이라, 남기면 같은 id 의 새 계정이 전 사람의 권한으로 서버를 부른다.
    @Override
    public void accountDeleted(String userId) {
        grants.deleteByUserId(userId);
        auths.deleteByUserId(userId);
    }

    /** 지금 at-rest 키가 아닌 것으로 봉인된 토큰을 옮긴다 — 키 교체 뒤 기동 때 부른다. */
    int resealAll() {
        int moved = 0;
        for (QuringMcpClientGrant g : grants.findAll()) {
            boolean stale = (g.getAccessToken() != null && !cipher.isCurrent(g.getAccessToken()))
                    || (g.getRefreshToken() != null && !cipher.isCurrent(g.getRefreshToken()));
            if (!stale) {
                continue;
            }
            String access = g.getAccessToken() == null ? null : cipher.reseal(g.getAccessToken());
            String refresh = g.getRefreshToken() == null ? null : cipher.reseal(g.getRefreshToken());
            Integer n = tx.execute(status -> grants.resealed(g.getGrantId(), access, refresh));
            moved += n == null ? 0 : n;
        }
        return moved;
    }

    // ===== 내부 =====

    // 신원이 비면 공용·남의 grant 로 대신하지 않고 거절한다 — 사람 사이로 새는 것을 막는 문이다.
    private static String requireActor(String person) {
        if (person == null || person.isBlank()) {
            throw new McpClientException("계정 연결 필요 — 사용자 식별 불가");
        }
        return person;
    }

    private static String serverUrl(URI server) {
        String url = server.toString().strip();
        url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        if (url.length() > MAX_SERVER_CHARS) {
            throw new McpClientException("MCP 서버 주소가 너무 길다 (" + url.length() + "자)");
        }
        return url;
    }

    static String nameOf(String server) {
        URI u = URI.create(server);
        return u.getRawAuthority() == null ? server : u.getRawAuthority();
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
