package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.mcp.oauth.PkceUtil;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSurface;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.URLDecoder;
import java.util.Base64;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * MCP 정방향 서버의 authorization server — client 등록, authorization code, token 발급과 access token 검증.
 *
 * <p>사람을 확인하는 일은 여기서 하지 않는다. 브라우저가 붙는 web_quvi 가 자기 로그인(IdP 포함)으로 사람을 확인하고 동의를
 * 받은 뒤 그 사람의 이름으로 {@link #issueCode} 를 부른다. 여기는 그 다음 — code 를 token 으로 바꾸고, token 을 MCP 호출에서
 * 검증한다.
 *
 * <p>client 등록은 Dynamic Client Registration 이 늘 열려 있고, 등록한 client 는 저장하지 않고 client id 자체에 서명해 담는다.
 * Client ID Metadata Document 는 허용 호스트({@code quvi.oauth.cimd.trusted-hosts})를 둔 배포에서만 받는다 — authorization
 * server 가 client 의 HTTPS 주소를 읽으러 나가야 해서(SSRF 면) 기본은 꺼져 있다({@link McpClientMetadataDocuments}).
 *
 * <p>공급자 경계는 기동할 때 확인하는 License 다 — 기동한 배포는 License 가 맞으므로 여기서 다시 묻지 않는다.
 */
@Slf4j
@Service
public class McpOAuthServer {

    public static final Duration ACCESS_TTL = Duration.ofHours(1);
    public static final Duration REFRESH_TTL = Duration.ofDays(30);
    public static final Duration CODE_TTL = Duration.ofSeconds(60);
    /** quvi-data 가 자기 MCP 를 부를 때 쓰는 token — 사람이 이미 로그인한 chat turn 하나 동안만 쓴다. */
    public static final Duration FIRST_PARTY_TTL = Duration.ofMinutes(15);
    public static final String FIRST_PARTY_CLIENT_ID = "quvi-orchestrator";

    public static final String PATH_PROTECTED_RESOURCE = "/.well-known/oauth-protected-resource";
    public static final String PATH_AUTHORIZATION_SERVER = "/.well-known/oauth-authorization-server";
    /** 브라우저가 여는 동의 화면 — web_quvi 가 그린다. */
    public static final String PATH_AUTHORIZE = "/oauth/authorize";
    public static final String PATH_TOKEN = "/oauth/token";
    public static final String PATH_REGISTER = "/oauth/register";
    /** RFC 7662 — 앞단 proxy 가 자기를 audience 로 한 token 의 주인을 확인하는 자리. */
    public static final String PATH_INTROSPECT = "/oauth/introspect";

    /** RFC 6749 §5.2 의 오류. {@code redirectable} 은 동의 화면이 client 의 redirect_uri 로 돌려보내도 되는가. */
    public static final class OAuthError extends RuntimeException {
        private final String code;
        private final boolean redirectable;

        public OAuthError(String code, String description, boolean redirectable) {
            super(description);
            this.code = code;
            this.redirectable = redirectable;
        }

        public String code() {
            return code;
        }

        public boolean redirectable() {
            return redirectable;
        }
    }

    /**
     * 동의 화면이 보여 주고 돌려줄 값. 검증을 통과한 뒤에만 만들어진다. {@code redirectUriSent} 는 요청이 redirect_uri 를
     * 직접 실었는가 — false 면 {@code redirectUri} 는 client 에 등록된 하나를 채운 값이다.
     */
    public record AuthorizeRequest(String clientId, String clientName, String redirectUri, boolean redirectUriSent,
                                   String state, String codeChallenge, String resource, String resourceName) {
    }

    public record TokenResponse(String accessToken, String refreshToken, long expiresIn) {
        public Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("access_token", accessToken);
            json.put("token_type", "Bearer");
            json.put("expires_in", expiresIn);
            if (refreshToken != null) {
                json.put("refresh_token", refreshToken);
            }
            return json;
        }
    }

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    static final int MAX_REDIRECT_URI_CHARS = 2048;
    private static final Set<String> NON_APP_SCHEMES = Set.of("javascript", "data", "vbscript", "file", "blob",
            "filesystem", "about", "view-source", "ftp", "ws", "wss", "mailto", "tel", "sms");

    private final McpOAuthTokens tokens;
    private final McpOAuthGrantStore grants;
    private final UserRepository userRepository;
    private final String baseUrl;
    /** 켜져 있고 QUVI 자신의 주소와 겹치지 않을 때만 있다 — 겹치면 그 token 이 QUVI 표면에 통해 버린다. */
    private final McpOAuthFrontResource front;
    private final McpClientMetadataDocuments clientMetadata;

    public McpOAuthServer(McpOAuthTokens tokens, McpOAuthGrantStore grants,
                          UserRepository userRepository, McpOAuthFrontResource frontResource,
                          McpClientMetadataDocuments clientMetadata,
                          PublicBaseUrl publicBaseUrl) {
        this.tokens = tokens;
        this.grants = grants;
        this.userRepository = userRepository;
        this.baseUrl = publicBaseUrl.value();
        this.front = usable(frontResource);
        this.clientMetadata = clientMetadata;
    }

    /**
     * 앞단 resource 의 주소가 QUVI 자신의 주소 — 배포 주소·표면·옛 별칭 {@code /mcp} — 와 같으면 그 audience 의 token 이 QUVI 표면에
     * 선다({@link #acceptsResource}). 그것은 token passthrough 를 뒤로 돌아 여는 것이라 켜지 않는다.
     */
    private McpOAuthFrontResource usable(McpOAuthFrontResource candidate) {
        if (candidate == null || !candidate.enabled()) {
            return null;
        }
        for (McpSurface surface : McpSurface.PATHS) {
            if (acceptsResource(candidate.url(), surface)) {
                log.warn("quvi.oauth.front-resource.url 이 QUVI 자신의 주소와 같아 켜지 않는다: {}", candidate.url());
                return null;
            }
        }
        return candidate;
    }

    // ── 주소 ────────────────────────────────────────────────────────────────

    public String issuer() {
        return baseUrl;
    }

    /** 표면의 canonical 주소 — token 의 audience 이자 protected resource metadata 의 {@code resource}. */
    public String resourceOf(McpSurface surface) {
        return baseUrl + surface.getPath();
    }

    public String resourceMetadataUrlOf(McpSurface surface) {
        return baseUrl + PATH_PROTECTED_RESOURCE + surface.getPath();
    }

    /** 401 에 싣는 {@code WWW-Authenticate} — client 는 여기서 authorization server 를 찾아간다. */
    public String challengeOf(McpSurface surface) {
        return "Bearer resource_metadata=\"" + resourceMetadataUrlOf(surface) + "\"";
    }

    /**
     * 이 token 이 이 표면에 쓰여도 되는가. 표면 주소, 옛 별칭 {@code /mcp}, 배포 주소 자체(모든 표면)를 받는다 —
     * client 는 자기가 붙은 주소 중 가장 구체적인 것을 보내되 덜 구체적인 것을 보내도 된다.
     */
    boolean acceptsResource(String resource, McpSurface surface) {
        String r = normalize(resource);
        if (r == null) {
            return false;
        }
        return r.equals(normalize(resourceOf(surface)))
                || r.equals(normalize(baseUrl))
                || (surface.servesOperations() && r.equals(normalize(baseUrl + McpServer.ENDPOINT_LEGACY)));
    }

    private boolean isKnownResource(String resource) {
        for (McpSurface surface : McpSurface.PATHS) {
            if (acceptsResource(resource, surface)) {
                return true;
            }
        }
        return front != null && front.matchesResource(resource);
    }

    // ── metadata ────────────────────────────────────────────────────────────

    public Map<String, Object> protectedResourceMetadata(McpSurface surface) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("resource", surface == null ? baseUrl : resourceOf(surface));
        json.put("authorization_servers", List.of(issuer()));
        json.put("bearer_methods_supported", List.of("header"));
        json.put("resource_name", surface == null ? "QUVI" : surface.getResourceName());
        return json;
    }

    public Map<String, Object> authorizationServerMetadata() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("issuer", issuer());
        json.put("authorization_endpoint", baseUrl + PATH_AUTHORIZE);
        json.put("token_endpoint", baseUrl + PATH_TOKEN);
        json.put("registration_endpoint", baseUrl + PATH_REGISTER);
        if (clientMetadata.enabled()) {
            json.put("client_id_metadata_document_supported", true);
        }
        json.put("response_types_supported", List.of("code"));
        json.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        json.put("code_challenge_methods_supported", List.of("S256"));
        json.put("token_endpoint_auth_methods_supported", front == null ? List.of("none")
                : List.of("none", "client_secret_basic", "client_secret_post"));
        if (front != null) {
            json.put("introspection_endpoint", baseUrl + PATH_INTROSPECT);
            json.put("introspection_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post"));
        }
        json.put("authorization_response_iss_parameter_supported", true);
        return json;
    }

    // ── client 등록 ─────────────────────────────────────────────────────────

    public Map<String, Object> register(Map<String, Object> request) {
        List<String> redirectUris = stringList(request.get("redirect_uris"));
        if (redirectUris.isEmpty()) {
            throw new OAuthError("invalid_redirect_uri", "redirect_uris is required", false);
        }
        // 등록한 목록이 서명된 client_id 에 그대로 담긴다 — 개수를 묶지 않으면 client_id 가 헤더·쿼리 한도를 넘는다.
        if (redirectUris.size() > McpClientMetadataDocuments.MAX_REDIRECT_URIS) {
            throw new OAuthError("invalid_redirect_uri", "at most " + McpClientMetadataDocuments.MAX_REDIRECT_URIS
                    + " redirect_uris are allowed", false);
        }
        for (String uri : redirectUris) {
            if (!isAcceptableRedirect(uri)) {
                throw new OAuthError("invalid_redirect_uri", "redirect_uri must be https, loopback http or an app's"
                        + " private-use scheme, without a fragment: " + uri, false);
            }
        }
        Object nameValue = request.get("client_name");
        String clientName = nameValue instanceof String s && !s.isBlank() ? s.trim() : "MCP client";
        if (clientName.length() > 100) {
            clientName = clientName.substring(0, 100);
        }
        long now = tokens.now();
        String clientId = tokens.sign(McpOAuthTokens.Claims.client(clientName, redirectUris,
                UUID.randomUUID().toString(), now));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("client_id", clientId);
        json.put("client_id_issued_at", now);
        json.put("client_name", clientName);
        json.put("redirect_uris", redirectUris);
        json.put("grant_types", List.of("authorization_code", "refresh_token"));
        json.put("response_types", List.of("code"));
        json.put("token_endpoint_auth_method", "none");
        return json;
    }

    // ── authorize ───────────────────────────────────────────────────────────

    /**
     * 동의 화면을 그리기 전의 검증. client 와 redirect_uri 가 틀리면 그 주소로 돌려보내지 않는다 — 누가 보낸 주소인지
     * 모르는 곳으로 사람을 보내게 된다. 그 둘이 맞은 뒤의 오류는 client 에게 돌려보낸다.
     */
    public AuthorizeRequest validateAuthorize(Map<String, String> params) {
        McpOAuthTokens.Claims client = clientOf(params.get("client_id"))
                .orElseThrow(() -> new OAuthError("invalid_client", "unknown client_id", false));
        String redirectUri = params.get("redirect_uri");
        boolean redirectUriSent = redirectUri != null;
        if (redirectUri == null && client.redirectUris().size() == 1) {
            redirectUri = client.redirectUris().get(0);
        }
        if (redirectUri == null || !redirectMatches(redirectUri, client.redirectUris())) {
            throw new OAuthError("invalid_request", "redirect_uri is not registered for this client", false);
        }
        if (!"code".equals(params.get("response_type"))) {
            throw new OAuthError("unsupported_response_type", "response_type must be code", true);
        }
        String challenge = params.get("code_challenge");
        if (challenge == null || challenge.isBlank() || !"S256".equals(params.get("code_challenge_method"))) {
            throw new OAuthError("invalid_request", "PKCE with code_challenge_method=S256 is required", true);
        }
        boolean frontClient = front != null && front.isClient(params.get("client_id"));
        String resource = params.get("resource");
        if (resource == null || resource.isBlank()) {
            resource = frontClient ? front.url() : baseUrl;
        }
        if (!isKnownResource(resource)) {
            throw new OAuthError("invalid_target", "unknown resource: " + resource, true);
        }
        // 앞단 proxy 의 client 는 자기 resource 의 token 만 받는다 — QUVI 의 표면을 직접 열 수 있어서는 안 된다.
        if (frontClient && !front.matchesResource(resource)) {
            throw new OAuthError("invalid_target", "this client may only ask for its own resource", true);
        }
        String resourceName = front != null && front.matchesResource(resource) ? front.name() : null;
        return new AuthorizeRequest(params.get("client_id"), client.clientName(), redirectUri,
                redirectUriSent, params.get("state"), challenge, resource, resourceName);
    }

    /**
     * 사람이 동의한 뒤 — 그 사람의 code. 등록된 사용자만 받는다(익명·가상 사용자는 MCP 로 들어오지 않는다).
     * {@code attributes} 는 그때 그 사람에게 실려 있던 권한 속성(헤더 값 그대로, 없으면 null)이다.
     */
    public String issueCode(String userId, AuthorizeRequest request, String attributes) {
        if (userRepository.findLive(userId).filter(User::isUsableNow).isEmpty()) {
            throw new OAuthError("access_denied", "only registered users can authorize an MCP client", true);
        }
        long now = tokens.now();
        return tokens.sign(McpOAuthTokens.Claims.code(userId, request.clientId(), request.resource(),
                // 요청이 싣지 않은 redirect_uri 는 교환에서도 요구하지 않는다(RFC 6749 4.1.3) — code 에 없으면 비교하지 않는다.
                request.redirectUriSent() ? request.redirectUri() : null, request.codeChallenge(),
                request.clientName(), attributes,
                UUID.randomUUID().toString(), now, now + CODE_TTL.toSeconds()));
    }

    /** client 에게 돌려보낼 주소 — code(또는 오류)와 state, 그리고 issuer({@code iss}, RFC 9207). */
    public String redirectWith(String redirectUri, Map<String, String> params) {
        StringBuilder sb = new StringBuilder(redirectUri);
        sb.append(redirectUri.contains("?") ? '&' : '?');
        Map<String, String> all = new LinkedHashMap<>(params);
        all.put("iss", issuer());
        boolean first = true;
        for (Map.Entry<String, String> e : all.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            if (!first) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=').append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            first = false;
        }
        return sb.toString();
    }

    // ── token ───────────────────────────────────────────────────────────────

    /**
     * @param authorization {@code Authorization} 헤더 값 — 비밀이 있는 client 가 {@code client_secret_basic} 으로 보낼 때만 쓴다
     */
    public TokenResponse token(Map<String, String> form, String authorization) {
        Map<String, String> authenticated = authenticateClient(form, authorization);
        boolean frontAuthenticated = authenticated != null;
        form = frontAuthenticated ? authenticated : form;
        String grantType = form.get("grant_type");
        if ("authorization_code".equals(grantType)) {
            return exchangeCode(form, frontAuthenticated);
        }
        if ("refresh_token".equals(grantType)) {
            return refresh(form, frontAuthenticated);
        }
        throw new OAuthError("unsupported_grant_type", "grant_type must be authorization_code or refresh_token", false);
    }

    private TokenResponse exchangeCode(Map<String, String> form, boolean frontAuthenticated) {
        McpOAuthTokens.Claims code = tokens.verify(form.get("code"), McpOAuthTokens.KIND_CODE)
                .orElseThrow(() -> new OAuthError("invalid_grant", "invalid or expired code", false));
        requireFrontSecret(code.clientId(), frontAuthenticated);
        if (!code.clientId().equals(form.get("client_id"))) {
            throw new OAuthError("invalid_grant", "code was issued to another client", false);
        }
        if (code.redirectUri() != null && !code.redirectUri().equals(form.get("redirect_uri"))) {
            throw new OAuthError("invalid_grant", "redirect_uri does not match the authorization request", false);
        }
        String verifier = form.get("code_verifier");
        if (verifier == null || !PkceUtil.challengeS256(verifier).equals(code.codeChallenge())) {
            log.warn("MCP OAuth: code 교환 거절 — PKCE verification failed (client={})", code.clientName());
            throw new OAuthError("invalid_grant", "PKCE verification failed", false);
        }
        String resource = form.get("resource");
        if (resource != null && !resource.isBlank()) {
            String requested = normalize(resource);
            if (requested == null || !requested.equals(normalize(code.resource()))) {
                throw new OAuthError("invalid_target", "resource does not match the authorization request", false);
            }
        }
        User holder = userRepository.findLive(code.sub()).filter(User::isUsableNow)
                .orElseThrow(() -> new OAuthError("invalid_grant", "the user no longer exists or cannot sign in",
                        false));
        if (predatesPassword(code.iat(), holder)) {
            log.warn("MCP OAuth: code 교환 거절 — the password changed after the approval (client={})", code.clientName());
            throw new OAuthError("invalid_grant", "the password changed after the approval", false);
        }
        // 모든 검사를 지난 뒤에 소진한다 — 앞서 소진하면 틀린 요청 하나(code 만 가진 쪽의 틀린 verifier 도)가 정상 client 의 교환을
        // 막는다. 틀린 verifier 를 거듭 내밀어 볼 시간은 code 수명뿐이다.
        if (!grants.claimCode(code.jti(), code.exp(), tokens.now())) {
            log.warn("MCP OAuth: code 교환 거절 — code already used (client={})", code.clientName());
            throw new OAuthError("invalid_grant", "code already used", false);
        }
        McpOAuthGrantStore.Grant grant;
        try {
            // 권한의 나이는 교환한 때가 아니라 동의한 때부터다 — 위 검사 뒤에 비밀번호가 바뀌어도 이 권한은 옛것으로 판정된다.
            grant = grants.create(code.sub(), code.clientId(), code.clientName(), code.resource(), code.attrs(),
                    code.iat());
        } catch (RuntimeException e) {
            // 권한을 저장하지 못했으면 소진도 거둔다 — 아니면 같은 code 로 다시 시도할 길이 없다.
            grants.releaseCode(code.jti(), e);
            throw e;
        }
        log.info("MCP OAuth: 권한을 냈다 (userId={}, client={})", code.sub(), code.clientName());
        return issue(grant);
    }

    private TokenResponse refresh(Map<String, String> form, boolean frontAuthenticated) {
        McpOAuthTokens.Claims presented = tokens.verify(form.get("refresh_token"), McpOAuthTokens.KIND_REFRESH)
                .orElseThrow(() -> new OAuthError("invalid_grant", "invalid or expired refresh_token", false));
        requireFrontSecret(presented.clientId(), frontAuthenticated);
        String clientId = form.get("client_id");
        if (clientId != null && !clientId.equals(presented.clientId())) {
            throw new OAuthError("invalid_grant", "refresh_token was issued to another client", false);
        }
        Optional<User> holder = userRepository.findLive(presented.sub());
        if (holder.isEmpty()) {
            grants.revokeAllFor(presented.sub());
            throw new OAuthError("invalid_grant", "the user no longer exists", false);
        }
        // 만료·회수는 되돌릴 수 있어 grant 를 지우지 않는다 — 복구된 사람의 client 는 다시 동의하지 않고 이어 쓴다.
        if (!holder.get().isUsableNow()) {
            throw new OAuthError("invalid_grant", "the user cannot sign in", false);
        }
        McpOAuthGrantStore.Grant grant = grants.rotate(presented.sub(), presented.grantId(), presented.jti())
                .orElseThrow(() -> new OAuthError("invalid_grant", "the grant was revoked", false));
        if (predatesPassword(grant.createdAt(), holder.get())) {
            grants.revoke(grant.userId(), grant.grantId());
            throw new OAuthError("invalid_grant", "the password changed after the grant", false);
        }
        return issue(grant);
    }

    private TokenResponse issue(McpOAuthGrantStore.Grant grant) {
        long now = tokens.now();
        String access = tokens.sign(McpOAuthTokens.Claims.access(grant.userId(), grant.clientId(),
                grant.resource(), grant.grantId(), grant.attributes(), UUID.randomUUID().toString(), now,
                now + ACCESS_TTL.toSeconds()));
        String refresh = tokens.sign(McpOAuthTokens.Claims.refresh(grant.userId(), grant.clientId(),
                grant.resource(), grant.grantId(), grant.refreshJti(), now, now + REFRESH_TTL.toSeconds()));
        return new TokenResponse(access, refresh, ACCESS_TTL.toSeconds());
    }

    /**
     * quvi-data 가 자기 MCP 를 부를 때의 token — 이미 로그인해 chat 을 쓰는 사람에게 동의를 다시 묻지 않는다. 권한 행을 만들지
     * 않고({@code grantId} 없음) refresh 도 없다. 수명은 {@link #FIRST_PARTY_TTL} 이라 요청 하나를 덮는다 — 호출하는 쪽이
     * 요청마다 새로 낸다.
     */
    public String firstPartyAccess(String userId, McpSurface surface, String attributes) {
        long now = tokens.now();
        return tokens.sign(McpOAuthTokens.Claims.access(userId, FIRST_PARTY_CLIENT_ID, resourceOf(surface), null,
                attributes, UUID.randomUUID().toString(), now, now + FIRST_PARTY_TTL.toSeconds()));
    }

    /**
     * 검증을 통과한 access token 의 주인과, 그 사람의 권한 속성(헤더 값 그대로, 없으면 null).
     *
     * @param firstParty quvi-data 가 자기 MCP 를 부르려고 낸 token({@link #firstPartyAccess})인가
     */
    public record Access(String userId, String attributes, boolean firstParty, String tokenId) {
        public Access(String userId, String attributes) {
            this(userId, attributes, false, null);
        }

        public Access(String userId, String attributes, boolean firstParty) {
            this(userId, attributes, firstParty, null);
        }
    }

    /** MCP 호출의 access token — 이 표면에 쓸 수 있고 권한이 살아 있으면 그 주인. */
    public Optional<Access> verifyAccess(String token, McpSurface surface) {
        McpOAuthTokens.Claims claims = tokens.verify(token, McpOAuthTokens.KIND_ACCESS).orElse(null);
        if (claims == null || !acceptsResource(claims.resource(), surface)) {
            return Optional.empty();
        }
        if (claims.grantId() != null && !grantStands(claims)) {
            return Optional.empty();
        }
        // 서명 키는 quvi-data 만 쥔다 — 이 client id 에 권한 행 없는 token 은 firstPartyAccess 말고는 나올 수 없다.
        boolean firstParty = FIRST_PARTY_CLIENT_ID.equals(claims.clientId()) && claims.grantId() == null;
        return Optional.of(new Access(claims.sub(), claims.attrs(), firstParty, claims.jti()));
    }

    /**
     * RFC 7662 — 앞단 proxy 가 받은 token 의 주인을 확인한다. 그 client 의 비밀을 보여야 하고, 그 client 의 resource 를 audience 로
     * 한 access token 만 {@code active: true} 다. 남의 audience 의 token 이나 QUVI 표면의 token 을 들고 와도 {@code active:
     * false} 라 사람을 알아내는 조회 창구가 되지 않는다. 권한이 거둬졌거나 사람이 지워졌으면 {@link #verifyAccess} 의 401
     * 조건과 같게 {@code active: false} 다. 권한 속성은 싣지 않는다 — 사람을 구분할 키만 있으면 된다.
     */
    public Map<String, Object> introspect(Map<String, String> form, String authorization) {
        String[] basic = basicCredentials(authorization);
        String clientId = basic != null ? basic[0] : form.get("client_id");
        String secret = basic != null ? basic[1] : form.get("client_secret");
        if (front == null || !front.authenticates(clientId, secret)) {
            log.warn("MCP OAuth: introspect 거절 — client authentication failed (client={})",
                    front == null ? "앞단 resource 꺼짐" : front.name());
            throw new OAuthError("invalid_client", "client authentication failed", false);
        }
        Map<String, Object> inactive = Map.of("active", false);
        McpOAuthTokens.Claims claims = tokens.verify(form.get("token"), McpOAuthTokens.KIND_ACCESS).orElse(null);
        if (claims == null || !front.matchesResource(claims.resource())
                || claims.grantId() == null || !grantStands(claims)
                || userRepository.findLive(claims.sub()).filter(User::isUsableNow).isEmpty()) {
            return inactive;
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("active", true);
        json.put("sub", claims.sub());
        json.put("iss", issuer());
        json.put("aud", claims.resource());
        json.put("exp", claims.exp());
        return json;
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private boolean grantStands(McpOAuthTokens.Claims claims) {
        McpOAuthGrantStore.Grant grant = grants.findCached(claims.sub(), claims.grantId()).orElse(null);
        return grant != null
                && userRepository.findLive(claims.sub())
                        .filter(user -> predatesPassword(grant.createdAt(), user)).isEmpty();
    }

    // 비밀번호는 quring 이 바꾸고 이쪽에 알리지 않는다 — 그 시각보다 먼저 동의한 권한은 서지 않는 것으로 본다. 옛 비밀번호를 쥔 쪽이
    // 동의한 것일 수 있다.
    private static boolean predatesPassword(long approvedAt, User user) {
        return user.getPasswordChangedAt() != null
                && approvedAt < user.getPasswordChangedAt().atZone(ZoneId.systemDefault()).toEpochSecond();
    }

    private Optional<McpOAuthTokens.Claims> clientOf(String clientId) {
        if (clientId == null) {
            return Optional.empty();
        }
        if (front != null && front.isClient(clientId)) {
            // 미리 등록한 client — redirect_uri 는 그 proxy 의 확인 주소 하나뿐이다.
            return Optional.of(McpOAuthTokens.Claims.client(front.name(), List.of(front.redirectUri()), null, 0));
        }
        if (McpClientMetadataDocuments.looksLikeClientIdUrl(clientId)) {
            // CIMD — client_id 가 문서 주소다. 서명된 client_id 는 이 모양이 아니다.
            return clientMetadata.resolve(clientId)
                    .map(c -> McpOAuthTokens.Claims.client(c.name(), c.redirectUris(), null, 0));
        }
        return tokens.verify(clientId, McpOAuthTokens.KIND_CLIENT);
    }

    /**
     * 비밀이 있는 client 가 요청에서 비밀을 보였으면 {@code client_id} 를 채운 form({@code client_secret_basic} 은 form 에 싣지
     * 않는다), 그 client 라고 말하지 않았으면 null 이다. 틀린 비밀은 {@code invalid_client}.
     */
    private Map<String, String> authenticateClient(Map<String, String> form, String authorization) {
        String[] basic = basicCredentials(authorization);
        String clientId = basic != null ? basic[0] : form.get("client_id");
        String secret = basic != null ? basic[1] : form.get("client_secret");
        if (front == null || !front.isClient(clientId)) {
            return null;
        }
        if (!front.authenticates(clientId, secret)) {
            log.warn("MCP OAuth: token 거절 — client authentication failed (client={})", front.name());
            throw new OAuthError("invalid_client", "client authentication failed", false);
        }
        Map<String, String> authenticated = new LinkedHashMap<>(form);
        authenticated.put("client_id", clientId);
        return authenticated;
    }

    // 요청이 무엇을 말했는지가 아니라 code·refresh token 이 누구에게 났는지로 잰다 — client_id 를 빼고 보낸 요청은
    // 비밀을 묻는 갈래를 타지 않으므로, 새어 나간 refresh token 하나로 그 audience 의 token 을 계속 받게 된다.
    private void requireFrontSecret(String issuedTo, boolean frontAuthenticated) {
        if (!frontAuthenticated && front != null && front.isClient(issuedTo)) {
            log.warn("MCP OAuth: token 거절 — client authentication failed, 비밀 없이 왔다 (client={})", front.name());
            throw new OAuthError("invalid_client", "client authentication failed", false);
        }
    }

    /** {@code Authorization: Basic} 의 id·비밀. RFC 6749 §2.3.1 에 따라 둘 다 form 인코딩을 푼다. 없거나 모양이 틀리면 null. */
    private static String[] basicCredentials(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            return null;
        }
        try {
            String decoded = new String(Base64.getDecoder().decode(authorization.substring(6).trim()),
                    StandardCharsets.UTF_8);
            int colon = decoded.indexOf(':');
            if (colon < 0) {
                return null;
            }
            return new String[] {URLDecoder.decode(decoded.substring(0, colon), StandardCharsets.UTF_8),
                    URLDecoder.decode(decoded.substring(colon + 1), StandardCharsets.UTF_8)};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // 등록은 인증이 없다 — code 를 평문 http 로 원격에 보내거나 브라우저·OS 가 스스로 여는 scheme 으로 사람을 보내는
    // client 는 여기서 막는다(OAuth 2.1·RFC 8252). 앱의 private-use scheme 은 reverse-DNS 가 아니어도 받는다 —
    // 점 없는 scheme(예: cursor://)을 쓰는 실제 client 가 있다.
    static boolean isAcceptableRedirect(String uri) {
        if (uri == null || uri.length() > MAX_REDIRECT_URI_CHARS) {
            return false;
        }
        try {
            URI u = URI.create(uri);
            if (!u.isAbsolute() || u.getFragment() != null) {
                return false;
            }
            String scheme = u.getScheme().toLowerCase(Locale.ROOT);
            String host = u.getHost() == null ? null : u.getHost().toLowerCase(Locale.ROOT);
            return switch (scheme) {
                case "https" -> host != null;
                case "http" -> host != null && LOOPBACK_HOSTS.contains(host);
                default -> !NON_APP_SCHEMES.contains(scheme);
            };
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 등록한 주소와 같아야 한다. 단 loopback 주소는 포트가 달라도 된다 — native client 는 실행마다 빈 포트를 쓴다(RFC 8252 §7.3). */
    static boolean redirectMatches(String requested, List<String> registered) {
        if (registered.contains(requested)) {
            return true;
        }
        URI req;
        try {
            req = URI.create(requested);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (req.getHost() == null || !LOOPBACK_HOSTS.contains(req.getHost().toLowerCase(Locale.ROOT))) {
            return false;
        }
        for (String r : registered) {
            try {
                URI reg = URI.create(r);
                if (reg.getHost() != null && reg.getHost().equalsIgnoreCase(req.getHost())
                        && eq(reg.getScheme(), req.getScheme()) && eq(reg.getPath(), req.getPath())
                        && eq(reg.getQuery(), req.getQuery())) {
                    return true;
                }
            } catch (IllegalArgumentException ignored) {
                // 등록할 때 걸렀다
            }
        }
        return false;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static List<String> stringList(Object value) {
        List<String> out = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof String s && !s.isBlank()) {
                    out.add(s.trim());
                }
            }
        }
        return out;
    }

    /**
     * 운영자가 {@code quvi.oauth.*} 에 적은 주소가 받을 만한가 — 받으면 null, 아니면 경고에 적을 사유. 그런 설정은 모두 이것으로
     * 판정한다: 한 곳만 조이면 설정마다 받는 주소가 달라진다.
     */
    static String httpUrlProblem(String url) {
        try {
            URI u = URI.create(url);
            boolean http = "https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme());
            if (!http || u.getHost() == null || u.getFragment() != null || u.getQuery() != null) {
                return "url 은 fragment·query 가 없는 http(s) 절대 주소여야 한다";
            }
            return null;
        } catch (IllegalArgumentException e) {
            return "url 을 읽을 수 없다";
        }
    }

    /** scheme·host 는 대소문자를 가리지 않고 끝의 {@code /} 를 떼고 견준다. */
    static String normalize(String uri) {
        if (uri == null || uri.isBlank()) {
            return null;
        }
        try {
            URI u = URI.create(uri.trim());
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            String port = u.getPort() == -1 ? "" : ":" + u.getPort();
            String path = u.getPath() == null ? "" : stripSlash(u.getPath());
            return scheme + "://" + host + port + path;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
