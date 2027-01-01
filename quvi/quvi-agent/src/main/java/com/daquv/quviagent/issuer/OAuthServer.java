package com.daquv.quviagent.issuer;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * quring 의 OAuth 인가 서버 — MCP 클라이언트(와 quring 을 부르는 프로그램)가 사람의 동의를 받아 access token 을 얻는다. quvi-data 의
 * 발급자를 옮긴 것이고 규칙이 같다: 클라이언트는 DCR(저장하지 않는 서명된 client_id)이나 허용 호스트의 CIMD 로 서고, PKCE S256 이
 * 필수이며, code 는 60초·한 번만, refresh 는 쓸 때마다 돈다. 다른 점은 access token 이 JWT 이고 사람의 역할·Universe 를 싣는다는 것.
 *
 * <p>불변식: client 나 redirect_uri 가 틀린 요청은 그 주소로 돌려보내지 않는다 — 동의 화면이 오류를 그린다. code·토큰은 그 순간 쓸 수
 * 있는 계정에만 나가고, code 는 동의한 로그인 세션이 끝나면 함께 못 쓴다. refresh 때도 계정을 다시 본다(만료·회수는 grant 를 지우지 않고 거절만 한다 — 되돌릴 수 있어서).
 *
 * <p>트랩: code·verifier·토큰 값은 로그·오류 문구에 싣지 않는다.
 */
@Slf4j
public class OAuthServer {

    static final String CLIENT = "qvc";
    static final String CODE = "qva";
    static final String REFRESH = "qvr";
    static final long CODE_SECONDS = 60;
    static final int MAX_REDIRECT_URI_CHARS = 2048;
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Set<String> NON_APP_SCHEMES = Set.of("javascript", "data", "vbscript", "file", "blob",
            "filesystem", "about", "view-source", "ftp", "ws", "wss", "mailto", "tel", "sms");

    /**
     * RFC 6749 §5.2 의 오류. {@code redirectable} 은 client 의 redirect_uri 로 돌려보내도 되는 오류인가 — 인가 요청에서는 client 와
     * redirect_uri 가 맞은 뒤의 오류만 그렇고, 그때 {@code redirectUri}·{@code state} 가 차 있다.
     */
    public static final class OAuthError extends RuntimeException {
        private final String code;
        private final boolean redirectable;
        private final String redirectUri;
        private final String state;

        OAuthError(String code, String description, boolean redirectable) {
            this(code, description, redirectable, null, null);
        }

        private OAuthError(String code, String description, boolean redirectable, String redirectUri, String state) {
            super(description, null, false, false);
            this.code = code;
            this.redirectable = redirectable;
            this.redirectUri = redirectUri;
            this.state = state;
        }

        OAuthError to(String redirectUri, String state) {
            return redirectable ? new OAuthError(code, getMessage(), true, redirectUri, state) : this;
        }

        public String code() {
            return code;
        }

        public boolean redirectable() {
            return redirectable && redirectUri != null;
        }

        public String redirectUri() {
            return redirectUri;
        }

        public String state() {
            return state;
        }
    }

    /** 검증을 지난 인가 요청 — 동의 화면이 보이는 값과 code 에 실을 값. */
    public record AuthorizeRequest(String clientId, String clientName, String redirectUri, boolean redirectUriSent,
                                   String state, String codeChallenge, String resource) {
    }

    private record Client(String name, List<String> redirectUris) {
    }

    private final IssuerSettings settings;
    private final Accounts accounts;
    private final AccessTokens tokens;
    private final Grants grants;
    private final SignedPayloads signed;
    private final ClientMetadataDocuments documents;
    private final LoginSessions sessions;
    private final AccountAudit audit;

    OAuthServer(IssuerSettings settings, Accounts accounts, AccessTokens tokens, Grants grants, SignedPayloads signed,
                ClientMetadataDocuments documents, LoginSessions sessions, AccountAudit audit) {
        this.settings = settings;
        this.accounts = accounts;
        this.tokens = tokens;
        this.grants = grants;
        this.signed = signed;
        this.documents = documents;
        this.sessions = sessions;
        this.audit = audit;
    }

    // ── metadata ────────────────────────────────────────────────────────────

    /** RFC 8414 의 문서이자 OIDC discovery 의 문서 — 검증하는 쪽은 {@code jwks_uri} 로 키를 찾는다. */
    public Map<String, Object> metadata() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("issuer", settings.issuer());
        m.put("authorization_endpoint", settings.endpoint("/oauth/authorize"));
        m.put("token_endpoint", settings.endpoint("/oauth/token"));
        m.put("registration_endpoint", settings.endpoint("/oauth/register"));
        m.put("jwks_uri", settings.endpoint("/oauth/jwks"));
        m.put("response_types_supported", List.of("code"));
        m.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        m.put("code_challenge_methods_supported", List.of("S256"));
        m.put("token_endpoint_auth_methods_supported", List.of("none"));
        m.put("subject_types_supported", List.of("public"));
        m.put("id_token_signing_alg_values_supported", List.of(SigningKeys.ALGORITHM));
        m.put("authorization_response_iss_parameter_supported", true);
        if (documents.enabled()) {
            m.put("client_id_metadata_document_supported", true);
        }
        return m;
    }

    // ── register (DCR) ──────────────────────────────────────────────────────

    public Map<String, Object> register(JsonNode request) {
        List<String> redirectUris = new ArrayList<>();
        for (JsonNode u : request.path("redirect_uris")) {
            if (u.isTextual() && !u.asText().isBlank()) {
                redirectUris.add(u.asText().strip());
            }
        }
        if (redirectUris.isEmpty()) {
            throw new OAuthError("invalid_redirect_uri", "redirect_uris is required", false);
        }
        // 등록한 목록이 서명된 client_id 에 그대로 담긴다 — 개수를 묶지 않으면 client_id 가 헤더·쿼리 한도를 넘는다.
        if (redirectUris.size() > ClientMetadataDocuments.MAX_REDIRECT_URIS) {
            throw new OAuthError("invalid_redirect_uri",
                    "at most " + ClientMetadataDocuments.MAX_REDIRECT_URIS + " redirect_uris are allowed", false);
        }
        for (String uri : redirectUris) {
            if (!isAcceptableRedirect(uri)) {
                throw new OAuthError("invalid_redirect_uri", "redirect_uri must be https, loopback http or an app's"
                        + " private-use scheme, without a fragment", false);
            }
        }
        String name = request.path("client_name").isTextual() ? request.path("client_name").asText().strip() : "";
        if (name.isEmpty()) {
            name = "MCP client";
        }
        if (name.length() > ClientMetadataDocuments.MAX_NAME_CHARS) {
            name = name.substring(0, ClientMetadataDocuments.MAX_NAME_CHARS);
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("n", name).put("j", UUID.randomUUID().toString());
        ArrayNode uris = body.putArray("r");
        redirectUris.forEach(uris::add);
        String clientId = signed.sign(CLIENT, body, 0);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("client_id", clientId);
        json.put("client_id_issued_at", System.currentTimeMillis() / 1000);
        json.put("client_name", name);
        json.put("redirect_uris", redirectUris);
        json.put("grant_types", List.of("authorization_code", "refresh_token"));
        json.put("response_types", List.of("code"));
        json.put("token_endpoint_auth_method", "none");
        return json;
    }

    // ── authorize ───────────────────────────────────────────────────────────

    public AuthorizeRequest validateAuthorize(Map<String, String> params) {
        Client client = clientOf(params.get("client_id"))
                .orElseThrow(() -> new OAuthError("invalid_client", "unknown client_id", false));
        String redirectUri = params.get("redirect_uri");
        boolean redirectUriSent = redirectUri != null;
        if (redirectUri == null && client.redirectUris().size() == 1) {
            redirectUri = client.redirectUris().get(0);
        }
        if (redirectUri == null || !redirectMatches(redirectUri, client.redirectUris())) {
            throw new OAuthError("invalid_request", "redirect_uri is not registered for this client", false);
        }
        try {
            if (!"code".equals(params.get("response_type"))) {
                throw new OAuthError("unsupported_response_type", "response_type must be code", true);
            }
            String challenge = params.get("code_challenge");
            if (challenge == null || challenge.isBlank() || !"S256".equals(params.get("code_challenge_method"))) {
                throw new OAuthError("invalid_request", "PKCE with code_challenge_method=S256 is required", true);
            }
            String resource = params.get("resource");
            if (resource == null || resource.isBlank()) {
                resource = settings.quringAudience();
            }
            if (!settings.knows(resource)) {
                throw new OAuthError("invalid_target", "unknown resource", true);
            }
            return new AuthorizeRequest(params.get("client_id"), client.name(), redirectUri, redirectUriSent,
                    params.get("state"), challenge, IssuerSettings.normalize(resource));
        } catch (OAuthError e) {
            throw e.to(redirectUri, params.get("state"));
        }
    }

    /**
     * 사람이 동의한 뒤 client 에게 돌려보낼 주소 — code 와 state, issuer({@code iss}, RFC 9207).
     *
     * @param loginSessionId 동의한 브라우저의 살아 있는 로그인 세션
     */
    public String approve(String userId, String loginSessionId, AuthorizeRequest request) {
        if (accounts.usable(userId).isEmpty()) {
            throw new OAuthError("access_denied", "the account cannot authorize a client", true)
                    .to(request.redirectUri(), request.state());
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode()
                .put("u", userId)
                .put("s", loginSessionId)
                .put("c", request.clientId())
                .put("n", request.clientName())
                .put("res", request.resource())
                .put("cc", request.codeChallenge())
                .put("j", UUID.randomUUID().toString());
        // 요청이 싣지 않은 redirect_uri 는 교환에서도 요구하지 않는다(RFC 6749 4.1.3).
        if (request.redirectUriSent()) {
            body.put("r", request.redirectUri());
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("code", signed.sign(CODE, body, CODE_SECONDS));
        params.put("state", request.state());
        return redirectWith(request.redirectUri(), params);
    }

    public String deny(AuthorizeRequest request) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("error", "access_denied");
        params.put("state", request.state());
        return redirectWith(request.redirectUri(), params);
    }

    public String redirectWith(String redirectUri, Map<String, String> params) {
        StringBuilder sb = new StringBuilder(redirectUri);
        sb.append(redirectUri.contains("?") ? '&' : '?');
        Map<String, String> all = new LinkedHashMap<>(params);
        all.put("iss", settings.issuer());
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

    TokenResponse token(Map<String, String> form) {
        String grantType = form.get("grant_type");
        if ("authorization_code".equals(grantType)) {
            return exchangeCode(form);
        }
        if ("refresh_token".equals(grantType)) {
            return refresh(form);
        }
        throw new OAuthError("unsupported_grant_type", "grant_type must be authorization_code or refresh_token", false);
    }

    private TokenResponse exchangeCode(Map<String, String> form) {
        JsonNode code = signed.verify(CODE, form.get("code"))
                .orElseThrow(() -> new OAuthError("invalid_grant", "invalid or expired code", false));
        String clientId = code.path("c").asText();
        if (!clientId.equals(form.get("client_id"))) {
            throw new OAuthError("invalid_grant", "code was issued to another client", false);
        }
        if (code.has("r") && !code.path("r").asText().equals(form.get("redirect_uri"))) {
            throw new OAuthError("invalid_grant", "redirect_uri does not match the authorization request", false);
        }
        String verifier = form.get("code_verifier");
        if (verifier == null || !challengeS256(verifier).equals(code.path("cc").asText())) {
            log.warn("authorization code refused: PKCE verification failed (client={})", code.path("n").asText());
            throw new OAuthError("invalid_grant", "PKCE verification failed", false);
        }
        String resource = form.get("resource");
        if (resource != null && !resource.isBlank()
                && !code.path("res").asText().equals(IssuerSettings.normalize(resource))) {
            throw new OAuthError("invalid_target", "resource does not match the authorization request", false);
        }
        String userId = code.path("u").asText();
        Account account = accounts.usable(userId).orElseThrow(() -> refused(userId, clientId));
        if (!sessions.isLive(code.path("s").asText(), userId)) {
            audit.record(userId, AuditEntry.Action.TOKEN_REFUSED, "oauth", "SIGN_IN_ENDED");
            throw new OAuthError("invalid_grant", "the sign-in that approved this code has ended", false);
        }
        // 모든 검사를 지난 뒤에 소진한다 — 앞서 소진하면 틀린 요청 하나가 정상 client 의 교환을 막는다.
        if (!grants.claimCode(code.path("j").asText(), code.path("exp").asLong())) {
            log.warn("authorization code refused: already used (client={})", code.path("n").asText());
            throw new OAuthError("invalid_grant", "code already used", false);
        }
        Grants.Created grant = grants.create(userId, code.path("n").asText(null));
        return issue(account, clientId, code.path("res").asText(), grant.grantId(), grant.refreshJti());
    }

    private TokenResponse refresh(Map<String, String> form) {
        JsonNode presented = signed.verify(REFRESH, form.get("refresh_token"))
                .orElseThrow(() -> new OAuthError("invalid_grant", "invalid or expired refresh_token", false));
        String clientId = presented.path("c").asText();
        if (form.get("client_id") != null && !form.get("client_id").equals(clientId)) {
            throw new OAuthError("invalid_grant", "refresh_token was issued to another client", false);
        }
        String userId = presented.path("u").asText();
        Account account = accounts.usable(userId).orElseThrow(() -> refused(userId, clientId));
        String next = grants.rotate(userId, presented.path("g").asText(), presented.path("j").asText())
                .orElseThrow(() -> new OAuthError("invalid_grant", "the grant was revoked", false));
        return issue(account, clientId, presented.path("res").asText(), presented.path("g").asText(), next);
    }

    private TokenResponse issue(Account account, String clientId, String resource, String grantId,
                                String refreshJti) {
        // 누가 부르는지는 토큰의 client_id 가 말한다 — 사람이 동의해 들인 그 client 다.
        AccessTokens.Minted access = tokens.mint(account, resource, clientId, settings.clientToken());
        ObjectNode refreshBody = JsonMappers.DEFAULT.createObjectNode()
                .put("u", account.userId()).put("c", clientId).put("res", resource).put("g", grantId)
                .put("j", refreshJti);
        audit.record(account.userId(), AuditEntry.Action.TOKEN_ISSUED, "oauth", "OK");
        return new TokenResponse(access.token(), "Bearer", settings.clientToken().toSeconds(),
                signed.sign(REFRESH, refreshBody, settings.refresh().toSeconds()));
    }

    private OAuthError refused(String userId, String clientId) {
        audit.record(userId, AuditEntry.Action.TOKEN_REFUSED, "oauth", "ACCOUNT_UNAVAILABLE");
        return new OAuthError("invalid_grant", "the account cannot sign in", false);
    }

    // ── clients ─────────────────────────────────────────────────────────────

    private Optional<Client> clientOf(String clientId) {
        if (clientId == null) {
            return Optional.empty();
        }
        if (ClientMetadataDocuments.looksLikeClientIdUrl(clientId)) {
            return documents.resolve(clientId).map(c -> new Client(c.name(), c.redirectUris()));
        }
        return signed.verify(CLIENT, clientId).map(b -> {
            List<String> uris = new ArrayList<>();
            b.path("r").forEach(u -> uris.add(u.asText()));
            return new Client(b.path("n").asText("MCP client"), List.copyOf(uris));
        });
    }

    // 등록은 인증이 없다 — code 를 평문 http 로 원격에 보내거나 브라우저·OS 가 스스로 여는 scheme 으로 사람을 보내는
    // client 는 여기서 막는다(OAuth 2.1·RFC 8252). 점 없는 private-use scheme(예: cursor://)도 받는다.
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

    /** 등록한 주소와 같아야 한다. 단 loopback 주소는 포트가 달라도 된다(RFC 8252 §7.3). */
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

    static String challengeS256(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
