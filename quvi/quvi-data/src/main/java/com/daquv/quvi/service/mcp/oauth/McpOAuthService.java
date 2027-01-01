package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.McpUserGrant;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.user.UserDeletionParticipant;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * MCP OAuth 2.1 client 오케스트레이션 (Phase 2).
 *
 * <p>discovery(initialize/tools/list)는 per-user 인증 없이 수행된다 — quvi-data 는 비-사용자(client_credentials)
 * 자격을 보유하지 않는다. 보호된 도구는 호출 시 per-user 토큰으로만 인증한다.
 *
 * resource(audience)=MCP Server endpoint(RFC 8707). access_token·refresh_token·client_secret 은 {@link SecretCipher} 암호화.
 */
@Slf4j
@Service
public class McpOAuthService implements UserDeletionParticipant {

    private static final long AUTH_STATE_TTL_MIN = 10;
    /** consent ticket TTL — 사용자가 안내 링크를 누를 때까지의 여유. */
    private static final long CONSENT_TICKET_TTL_MIN = 15;
    static final String CONSENT_TICKET_PURPOSE = "quvi-mcp-consent-ticket-v1";
    /** auth_state 에서 consent ticket 의 대기 행을 AS 왕복 state 와 가르는 접두. */
    static final String CONSENT_TICKET_STATE_PREFIX = "ticket-";
    /** authorize 를 연 브라우저에 심는 cookie 이름의 접두 — 뒤에 MCP Server id 가 붙는다. web_quvi 프록시가 이 접두만 통과시킨다. */
    public static final String BROWSER_COOKIE_PREFIX = "quvi_mcp_oauth_";
    static final String BROWSER_BINDING_PURPOSE = "quvi-mcp-oauth-browser-binding-v1";

    private final RemoteMcpServerRepository serverRepository;
    private final McpUserGrantRepository grantRepository;
    private final McpAuthStateRepository authStateRepository;
    private final OAuthDiscoveryService discoveryService;
    private final OAuthTokenClient tokenClient;
    private final SecretCipher cipher;
    private final McpOAuthSigningKey signingKey;
    private final PublicBaseUrl publicBaseUrl;
    private final TransactionOperations transactionOperations;
    private final RefreshTurns turns;
    private final Clock clock;
    private volatile SecretCipher ticketCipher;

    @Autowired
    public McpOAuthService(RemoteMcpServerRepository serverRepository, McpUserGrantRepository grantRepository,
                           McpAuthStateRepository authStateRepository, OAuthDiscoveryService discoveryService,
                           OAuthTokenClient tokenClient, SecretCipher cipher, McpOAuthSigningKey signingKey,
                           PublicBaseUrl publicBaseUrl, TransactionOperations transactionOperations,
                           RefreshTurns turns) {
        this(serverRepository, grantRepository, authStateRepository, discoveryService, tokenClient, cipher,
                signingKey, publicBaseUrl, transactionOperations, turns, Clock.systemUTC());
    }

    McpOAuthService(RemoteMcpServerRepository serverRepository, McpUserGrantRepository grantRepository,
                    McpAuthStateRepository authStateRepository, OAuthDiscoveryService discoveryService,
                    OAuthTokenClient tokenClient, SecretCipher cipher, McpOAuthSigningKey signingKey,
                    PublicBaseUrl publicBaseUrl, TransactionOperations transactionOperations,
                    RefreshTurns turns, Clock clock) {
        this.serverRepository = serverRepository;
        this.grantRepository = grantRepository;
        this.authStateRepository = authStateRepository;
        this.discoveryService = discoveryService;
        this.tokenClient = tokenClient;
        this.cipher = cipher;
        this.signingKey = signingKey;
        this.publicBaseUrl = publicBaseUrl;
        this.transactionOperations = transactionOperations;
        this.turns = turns;
        this.clock = clock;
    }

    // ===== consent =====

    /**
     * 사용자가 인증을 시작할 quvi 엔드포인트 URL (ConsentRequired 안내용).
     *
     * <p>consent 를 트리거한 시점에 quvi-data 가 <b>이미 아는</b> 행위자({@code userId})를 암호화 ticket 으로 실어 보낸다.
     * 브라우저(예: Chat 사용자)엔 quvi session 이 없으므로 이 ticket 이 authorize 단계의 행위자 신원을 운반한다 — 재로그인 없이.
     * ticket 은 <b>quvi-data 내부용</b>이라 AS 로 가지 않는다(OAuth 표준 authorize 요청은 불변). AES-GCM 으로 변조·열람을
     * 차단하고 짧은 TTL 을 둔다. 신원 운반은 AS 왕복 구간의 {@code state}(McpAuthState)와
     * 같은 원리를, 그 한 칸 앞 구간(consent 트리거→브라우저 도착)으로 확장한 것이다.
     */
    public String authorizeInitUrl(RemoteMcpServer server, String userId) {
        return base() + "/mcp/oauth/authorize?server=" + enc(server.getAlias())
                + "&ticket=" + enc(mintConsentTicket(server, userId));
    }

    /**
     * consent ticket 발급: {@code exp|serverId|handle|userId} 를 AES-GCM 으로 봉인하고, handle 을 키로 한 대기 행을
     * auth_state 에 남긴다. AS 로 가지 않는 quvi-data 내부 값.
     */
    // ticket URL 은 답변으로 대화 기록에 남는다 — 대기 행이 없으면 TTL 안에 그 기록을 본 누구나 몇 번이고 열어
    // 자기 AS 계정을 이 사용자의 grant 로 묶을 수 있다. 행을 지우는 쪽만 통과시켜 한 번만 쓰이게 한다.
    public String mintConsentTicket(RemoteMcpServer server, String userId) {
        requireActor(userId);
        log.info("MCP consent ticket 발급 (user={}, alias={})", userId, server.getAlias());
        String handle = CONSENT_TICKET_STATE_PREFIX + PkceUtil.newState();
        LocalDateTime now = LocalDateTime.now();
        // 대기 행은 AS 로 가지 않는다 — verifier·redirect 는 NOT NULL 열을 채울 뿐 쓰이지 않는다.
        authStateRepository.save(McpAuthState.builder()
                .state(handle)
                .userId(userId)
                .mcpServerId(server.getId())
                .codeVerifier(PkceUtil.newVerifier())
                .redirectUri(callbackUrl())
                .createdAt(now)
                .expiresAt(now.plusMinutes(CONSENT_TICKET_TTL_MIN))
                .build());
        long exp = clock.instant().getEpochSecond() + CONSENT_TICKET_TTL_MIN * 60;
        return ticketCipher().encrypt(exp + "|" + server.getId() + "|" + handle + "|" + userId);
    }

    /**
     * consent ticket 을 소비하고 그 행위자(userId)를 돌려준다. ticket 은 발급된 MCP Server({@code serverAlias})에서 한 번만 풀린다.
     * 변조(GCM tag 실패)·형식오류·만료·다른 MCP Server·이미 쓰인 ticket 이면 {@link McpToolClient.McpClientException}.
     */
    public String resolveConsentTicket(String ticket, String serverAlias) {
        String plain;
        try {
            plain = ticketCipher().decrypt(ticket);
        } catch (Exception e) {
            // 변조(보안)와 instance 간 서명 키 불일치(배포 오구성)가 같은 실패로 보인다 — 구분은 운영자 몫이라 흔적을 남긴다. ticket 은 찍지 않는다.
            log.warn("MCP consent ticket 복호 실패 — 변조 또는 instance 간 서명 키 불일치: {}", e.toString());
            throw new McpToolClient.McpClientException("유효하지 않은 consent ticket", e);
        }
        // userId 가 '|' 를 품어도 되게 마지막 칸으로 두고 칸 수를 제한해 자른다.
        String[] parts = plain.split("\\|", 4);
        if (parts.length < 4) {
            throw new McpToolClient.McpClientException("손상된 consent ticket");
        }
        long exp;
        long serverId;
        try {
            exp = Long.parseLong(parts[0]);
            serverId = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            throw new McpToolClient.McpClientException("손상된 consent ticket");
        }
        if (clock.instant().getEpochSecond() > exp) {
            throw new McpToolClient.McpClientException("만료된 consent ticket — 다시 시도하세요");
        }
        String handle = parts[2];
        String userId = parts[3];
        boolean sameServer = serverRepository.findByAlias(serverAlias)
                .map(s -> Long.valueOf(serverId).equals(s.getId()))
                .orElse(false);
        if (!sameServer) {
            throw new McpToolClient.McpClientException("다른 MCP Server 의 consent ticket");
        }
        // 지운 행 수로 판정한다 — 같은 ticket 이 두 instance 에 동시에 와도 한쪽만 1 을 받는다.
        if (authStateRepository.consumeConsentTicket(handle, userId, serverId) != 1) {
            throw new McpToolClient.McpClientException("이미 사용되었거나 만료된 consent ticket — 다시 시도하세요");
        }
        return userId;
    }

    // at-rest cipher 를 쓰지 않는다 — 키가 없는 배포에서 그쪽은 평문 통과라, 손으로 쓴 "exp|아무개" 가 ticket 으로 통한다.
    // ticket 은 저장되는 비밀이 아니라 신원을 실어 나르는 값이라 at-rest 키 유무와 무관하게 늘 봉인돼야 한다.
    // 서명 키는 배포 단위로 공유돼 다른 instance 가 낸 ticket 도 풀린다.
    private SecretCipher ticketCipher() {
        SecretCipher c = ticketCipher;
        if (c == null) {
            c = SecretCipher.withKey(signingKey.derive(CONSENT_TICKET_PURPOSE));
            ticketCipher = c;
        }
        return c;
    }

    /**
     * AS authorize 로 보낼 주소와, 그 302 응답에 실을 {@code Set-Cookie} 값.
     * cookie 를 받은 브라우저에서 돌아온 callback 만 grant 를 남긴다.
     */
    public record AuthorizationStart(String authorizeUrl, String browserCookie) {
    }

    /** authorize 시작: state/PKCE 생성·저장 후 AS authorize URL 과 브라우저 cookie 를 만들어 반환(컨트롤러가 redirect). */
    @Transactional
    public AuthorizationStart startAuthorization(String serverAlias, String userId) {
        requireActor(userId);
        RemoteMcpServer server = serverRepository.findByAlias(serverAlias)
                .orElseThrow(() -> new McpToolClient.McpClientException("MCP Server 없음: " + serverAlias));
        OAuthEndpoints ep = discoveryService.resolve(server);

        String verifier = PkceUtil.newVerifier();
        String challenge = PkceUtil.challengeS256(verifier);
        String state = PkceUtil.newState();
        String redirectUri = callbackUrl();

        log.info("MCP OAuth authorize 시작 — auth_state 저장 (user={}, alias={})", userId, serverAlias);
        // state 는 callback 에서만 지워지므로, 버려지거나 AS 에서 거절된 consent 의 행(PKCE verifier 포함)은 여기서 걷는다.
        authStateRepository.deleteByExpiresAtBefore(LocalDateTime.now());
        authStateRepository.save(McpAuthState.builder()
                .state(state)
                .userId(userId)
                .mcpServerId(server.getId())
                .codeVerifier(verifier)
                .redirectUri(redirectUri)
                .createdAt(LocalDateTime.now())
                .expiresAt(LocalDateTime.now().plusMinutes(AUTH_STATE_TTL_MIN))
                .build());

        StringBuilder url = new StringBuilder(ep.authorizationEndpoint());
        url.append(ep.authorizationEndpoint().contains("?") ? "&" : "?");
        url.append("response_type=code");
        url.append("&client_id=").append(enc(server.getOauthClientId()));
        url.append("&redirect_uri=").append(enc(redirectUri));
        url.append("&state=").append(enc(state));
        url.append("&code_challenge=").append(enc(challenge));
        url.append("&code_challenge_method=S256");
        url.append("&resource=").append(enc(resourceOf(server)));
        if (server.getOauthScopes() != null && !server.getOauthScopes().isBlank()) {
            url.append("&scope=").append(enc(server.getOauthScopes().trim()));
        }
        return new AuthorizationStart(url.toString(), browserCookie(server.getId(), state));
    }

    // state 만으로는 누구의 브라우저에서 돌아왔는지 모른다 — 302 를 따라가지 않고 AS 주소만 떼어 동료에게 건네면, 동료의
    // 동의가 이 사람의 grant 로 남는다. 그 주소를 연 브라우저엔 이 cookie 가 없어 callback 이 거절된다.
    // 값을 알아도 남의 브라우저에 심을 수는 없으니 난수를 따로 저장하지 않고 state 에서 뜬다. 신원이 아니라 브라우저 묶음이다.
    // Path 를 주지 않는다 — 브라우저가 연 주소(프록시 뒤면 /mcp/oauth, quvi 직접이면 /v3/mcp/oauth)가 기본 path 가 된다.
    private String browserCookie(Long serverId, String state) {
        return ResponseCookie.from(BROWSER_COOKIE_PREFIX + serverId, browserBinding(state))
                .httpOnly(true)
                .secure(base().startsWith("https://"))
                .sameSite("Lax")
                .maxAge(Duration.ofMinutes(AUTH_STATE_TTL_MIN))
                .build()
                .toString();
    }

    String browserBinding(String state) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey.derive(BROWSER_BINDING_PURPOSE), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(state.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("MCP OAuth 브라우저 묶음 값 생성 실패", e);
        }
    }

    /**
     * callback: state 검증 → code 교환 → grant 저장. 반환=서버 alias(성공 페이지용).
     * {@code browserCookies} 는 callback 요청에 실려 온 cookie(이름→값) — 비어 있어도 된다(그때는 거절).
     */
    // @Transactional 을 두지 않는다 — state 소비가 이후 실패(만료·토큰 교환 오류 등)와 함께 롤백되면 실패한 state 가 만료까지 재사용된다.
    // AS 왕복(discovery·code 교환)이 트랜잭션 안에 들지 않는 효과도 있다. grant 저장만 자기 트랜잭션이다.
    public String completeCallback(String state, String code, Map<String, String> browserCookies) {
        // consent ticket 의 대기 행은 AS 가 돌려준 state 가 아니다 — callback 으로 쓰이게 두지 않는다.
        if (state.startsWith(CONSENT_TICKET_STATE_PREFIX)) {
            throw new McpToolClient.McpClientException("알 수 없는/만료된 state");
        }
        McpAuthState authState = authStateRepository.findById(state)
                .orElseThrow(() -> new McpToolClient.McpClientException("알 수 없는/만료된 state"));
        // 지운 행 수로 판정한다 — 같은 state 가 동시에 두 번 와도 한쪽만 1 을 받는다.
        if (authStateRepository.consumeState(state) != 1) {
            throw new McpToolClient.McpClientException("알 수 없는/만료된 state");
        }
        if (authState.expired()) {
            throw new McpToolClient.McpClientException("만료된 인증 요청 — 다시 시도하세요");
        }
        // state 를 먼저 소비한 뒤 거절한다 — 남의 브라우저로 흘러간 state 는 그 자리에서 죽는다.
        String sentBinding = browserCookies.get(BROWSER_COOKIE_PREFIX + authState.getMcpServerId());
        if (sentBinding == null || !MessageDigest.isEqual(
                sentBinding.getBytes(StandardCharsets.UTF_8),
                browserBinding(state).getBytes(StandardCharsets.UTF_8))) {
            throw new McpToolClient.McpClientException("인증을 시작한 브라우저에서 돌아온 callback 이 아님 (user="
                    + authState.getUserId() + ", cookie " + (sentBinding == null ? "없음" : "불일치") + ")");
        }
        // grant 주인은 반드시 auth_state 가 운반한 chat 사용자여야 한다 — 빈/손상 신원이면 grant 저장 금지.
        String actor = requireActor(authState.getUserId());
        RemoteMcpServer server = serverRepository.findById(authState.getMcpServerId())
                .orElseThrow(() -> new McpToolClient.McpClientException("MCP Server 없음(id=" + authState.getMcpServerId() + ")"));
        OAuthEndpoints ep = discoveryService.resolve(server);

        OAuthTokenResponse tok = tokenClient.exchangeCode(
                ep.tokenEndpoint(), server.getOauthClientId(), decryptSecret(server),
                code, authState.getCodeVerifier(), authState.getRedirectUri(), resourceOf(server));

        transactionOperations.executeWithoutResult(status -> upsertGrant(actor, server, tok));
        log.info("MCP OAuth grant 저장 (user={}, alias={})", actor, server.getAlias());
        return server.getAlias();
    }

    // ===== token 획득 =====

    /**
     * per-user 유효 access token. 만료면 refresh. <b>grant 가 없거나 죽었으면 empty</b> — 호출자는 empty 를
     * ConsentRequired(재인증 안내) 로 번역한다.
     *
     * <p>refresh 거절은 "일시 실패"가 아니라 grant 의 사망이다: AS 가 4xx 로 되돌린 refresh_token 은 다시
     * 시도해도 살아나지 않는다. 그 행을 남겨두면 (1) 호출자가 empty 를 못 받아 재인증 안내가 영원히 안 나가고
     * (2) 매 도구 호출이 죽은 토큰으로 AS 를 두드린다.
     */
    // @Transactional 을 두지 않는다 — AS 왕복(discovery·refresh, 각각 최대 response-timeout)이 트랜잭션 안에 들면 AS 가 멈춘
    // 동안 만료를 맞은 호출마다 DB connection 을 하나씩 쥐어 풀이 빈다. 읽기와 쓰기만 각자 짧은 트랜잭션이다.
    public Optional<String> userAccessToken(RemoteMcpServer server, String userId) {
        requireActor(userId);
        Optional<McpUserGrant> opt = grantRepository.findByUserIdAndMcpServerId(userId, server.getId());
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        McpUserGrant grant = opt.get();
        if (grant.accessTokenValid()) {
            return Optional.of(cipher.open(grant.getAccessTokenEnc()));
        }
        if (grant.getRefreshTokenEnc() == null || grant.getRefreshTokenEnc().isBlank()) {
            return Optional.empty();
        }
        OAuthEndpoints ep = discoveryService.resolve(server);
        try (RefreshTurns.Turn turn = turns.take(userId, String.valueOf(server.getId()))) {
            return refreshInTurn(server, userId, ep);
        }
    }

    private Optional<String> refreshInTurn(RemoteMcpServer server, String userId, OAuthEndpoints ep) {
        // 기다리는 사이 앞선 호출이 새로 받았거나 지웠다 — 차례 앞에서 읽은 grant 로 보내면 이미 쓴 refresh token 이 나간다.
        Optional<McpUserGrant> opt = grantRepository.findByUserIdAndMcpServerId(userId, server.getId());
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        McpUserGrant grant = opt.get();
        if (grant.accessTokenValid()) {
            return Optional.of(cipher.open(grant.getAccessTokenEnc()));
        }
        String sentRefreshEnc = grant.getRefreshTokenEnc();
        if (sentRefreshEnc == null || sentRefreshEnc.isBlank()) {
            return Optional.empty();
        }
        OAuthTokenResponse tok;
        try {
            tok = tokenClient.refresh(
                    ep.tokenEndpoint(), server.getOauthClientId(), decryptSecret(server),
                    cipher.open(sentRefreshEnc), resourceOf(server));
        } catch (OAuthGrantRejectedException rejected) {
            // 일시 장애(5xx·타임아웃)는 이 타입으로 오지 않는다 — 그때 지우면 AS 가 한 번 흔들릴 때
            // 전 사용자가 재인증을 하게 된다.
            log.warn("MCP refresh 거절 — grant 폐기 후 재인증 요구 (user={}, alias={}, status={}, error={})",
                    userId, server.getAlias(), rejected.statusCode(), rejected.error());
            // AS 를 기다리는 사이 사람이 다시 동의했으면 그 grant 는 살아 있다 — 보낸 refresh 그대로일 때만 지우고, 아니면 새로
            // 저장된 access token 을 쓴다. empty 를 돌려주면 살아 있는 연결에 재인증 안내가 나간다.
            Optional<String> rotatedAccess = transactionOperations.execute(status -> {
                Optional<McpUserGrant> current = grantRepository.findByUserIdAndMcpServerId(userId, server.getId());
                if (current.isEmpty()) {
                    return Optional.<String>empty();
                }
                if (!sentRefreshEnc.equals(current.get().getRefreshTokenEnc())) {
                    return current.get().accessTokenValid()
                            ? Optional.of(cipher.open(current.get().getAccessTokenEnc()))
                            : Optional.<String>empty();
                }
                grantRepository.delete(current.get());
                return Optional.<String>empty();
            });
            return rotatedAccess == null ? Optional.empty() : rotatedAccess;
        }
        // 다시 읽어 그 행에 쓴다 — 먼저 읽은 객체를 save 하면, AS 를 기다리는 사이 지워진 grant(연결 해제·사용자 삭제)가 되살아난다.
        boolean stored = Boolean.TRUE.equals(transactionOperations.execute(status ->
                grantRepository.findByUserIdAndMcpServerId(userId, server.getId())
                        .map(current -> {
                            applyToken(current, server, tok);
                            current.setUpdatedAt(LocalDateTime.now());
                            grantRepository.save(current);
                            return true;
                        })
                        .orElse(false)));
        return stored ? Optional.of(tok.accessToken()) : Optional.empty();
    }

    // grant 는 외부 도구의 refresh/access token 이라, 남기면 같은 id 의 새 계정이 전 사람의 권한으로 외부 도구를 부른다.
    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        grantRepository.deleteByUserId(userId);
        authStateRepository.deleteByUserId(userId);
    }

    // ===== 내부 =====

    private void upsertGrant(String userId, RemoteMcpServer server, OAuthTokenResponse tok) {
        requireActor(userId);
        McpUserGrant grant = grantRepository.findByUserIdAndMcpServerId(userId, server.getId())
                .orElseGet(() -> McpUserGrant.builder()
                        .userId(userId).mcpServerId(server.getId())
                        .createdAt(LocalDateTime.now()).build());
        applyToken(grant, server, tok);
        grant.setUpdatedAt(LocalDateTime.now());
        grantRepository.save(grant);
    }

    private void applyToken(McpUserGrant grant, RemoteMcpServer server, OAuthTokenResponse tok) {
        grant.setAccessTokenEnc(cipher.encrypt(tok.accessToken()));
        grant.setAccessExpiresAt(LocalDateTime.now().plusSeconds(tok.expiresIn()));
        grant.setScopes(tok.scope() != null ? tok.scope() : server.getOauthScopes());
        grant.setResource(resourceOf(server));
        // refresh 회전: 새 refresh 가 오면 교체, 아니면 기존 유지. 유지하는 값도 행과 함께 다시 쓰이므로 키가 없던 때의 평문이면 봉인한다.
        if (tok.refreshToken() != null && !tok.refreshToken().isBlank()) {
            grant.setRefreshTokenEnc(cipher.encrypt(tok.refreshToken()));
        } else {
            grant.setRefreshTokenEnc(cipher.reseal(grant.getRefreshTokenEnc()));
        }
    }

    /**
     * OAUTH per-user 경로는 행위자(chat 사용자) 식별이 필수다 — 신원이 비면 공용/타인 grant 로 절대
     * 대체하지 않고 거부한다(cross-user 유출 차단). 'qv_dev' 같은
     * 공용 placeholder 의 silent 사용을 막는 fail-closed 게이트.
     */
    private static String requireActor(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new McpToolClient.McpClientException("계정 연결 필요 — 사용자 식별 불가 (chat 신원 누락)");
        }
        return userId;
    }

    private String decryptSecret(RemoteMcpServer server) {
        return cipher.open(server.getOauthClientSecretEnc());
    }

    private String resourceOf(RemoteMcpServer server) {
        return server.primaryEndpoint(); // RFC 8707 canonical URI
    }

    /** 원격 MCP 서버의 인가 서버가 허용 목록에 올려야 하는 주소 — 서버를 붙이는 쪽에 건넨다. */
    public String callbackUrl() {
        return base() + "/mcp/oauth/callback";
    }

    private String base() {
        return publicBaseUrl.value();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
