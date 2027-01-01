package com.daquv.quviagent.issuer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.AccountApi;
import com.daquv.quviagent.contract.AuthApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.relay.AuditEntry;
import com.fasterxml.jackson.databind.JsonNode;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 발급자의 바깥 면 — discovery·JWKS·클라이언트 등록·토큰(이 주소들은 quring-web 이 그대로 넘긴다)과, 동의 화면이 부르는
 * {@code /api/oauth/authorize/*}(로그인 세션 쿠키로 사람을 안다). 서명 키를 당장 가는 System Admin 의 길도 여기 있다.
 */
@RestController
class OAuthController {

    private final OAuthServer server;
    private final SigningKeys keys;
    private final LoginSessions sessions;
    private final IdentityVerifier identity;
    private final Accounts accounts;
    private final AccountAudit audit;
    private final SigningKeyOperations signingKeys;

    OAuthController(OAuthServer server, SigningKeys keys, LoginSessions sessions, IdentityVerifier identity,
                    Accounts accounts, AccountAudit audit, SigningKeyOperations signingKeys) {
        this.signingKeys = signingKeys;
        this.server = server;
        this.keys = keys;
        this.sessions = sessions;
        this.identity = identity;
        this.accounts = accounts;
        this.audit = audit;
    }

    @GetMapping({"/.well-known/oauth-authorization-server", "/.well-known/openid-configuration"})
    Map<String, Object> metadata() {
        return server.metadata();
    }

    @GetMapping(path = "/oauth/jwks", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<String> jwks() {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(keys.jwks());
    }

    @PostMapping(path = "/oauth/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> register(@RequestBody JsonNode body) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                    .body(server.register(body));
        } catch (OAuthServer.OAuthError e) {
            return oauthError(e, HttpStatus.BAD_REQUEST);
        }
    }

    @PostMapping(path = "/oauth/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<?> token(@RequestParam MultiValueMap<String, String> form) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(server.token(form.toSingleValueMap()));
        } catch (OAuthServer.OAuthError e) {
            return oauthError(e, "invalid_client".equals(e.code()) ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_REQUEST);
        }
    }

    /** 동의 화면이 그리기 전에 묻는다 — client·redirect_uri 가 틀리면 그 주소로 보내지 않고 화면에 쓴다. */
    @GetMapping("/api/oauth/authorize/request")
    ResponseEntity<?> request(HttpServletRequest request, @RequestParam Map<String, String> params) {
        if (signedIn(request).isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
        }
        try {
            OAuthServer.AuthorizeRequest r = server.validateAuthorize(params);
            return ResponseEntity.ok(new AuthApi.ConsentRequest(r.clientName(), r.redirectUri(), r.resource()));
        } catch (OAuthServer.OAuthError e) {
            return consentError(e);
        }
    }

    @PostMapping(path = "/api/oauth/authorize/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> decision(HttpServletRequest request, @RequestBody AuthApi.ConsentDecision body) {
        Optional<String> userId = signedIn(request);
        if (userId.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
        }
        Optional<String> session = sessions.liveSessionOf(AuthCookies.read(request, AuthCookies.LOGIN), userId.get());
        if (session.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
        }
        Map<String, String> params = body.params() == null ? Map.of() : body.params();
        try {
            OAuthServer.AuthorizeRequest r = server.validateAuthorize(params);
            String location = body.approve() ? server.approve(userId.get(), session.get(), r) : server.deny(r);
            return ResponseEntity.ok(new AuthApi.ConsentLocation(location));
        } catch (OAuthServer.OAuthError e) {
            return consentError(e);
        }
    }

    /** 서명 키를 당장 간다 — System Admin 만. 옛 키는 그 키로 찍은 토큰이 만료될 때까지 JWKS 에 남는다. */
    @PostMapping("/api/admin/signing-keys/rotate")
    ResponseEntity<?> rotate(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        try {
            return ResponseEntity.ok(signingKeys.rotate(person.get().userId()));
        } catch (SystemAdmins.Refused e) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
        }
    }

    private Optional<String> signedIn(HttpServletRequest request) {
        return sessions.resolve(AuthCookies.read(request, AuthCookies.LOGIN))
                .filter(userId -> accounts.usable(userId).isPresent());
    }

    // client·redirect_uri 가 맞은 뒤의 오류는 client 에게 돌려보낼 주소를 함께 준다 — 화면은 그 주소로만 보낸다.
    private ResponseEntity<?> consentError(OAuthServer.OAuthError e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "oauth." + e.code());
        body.put("message", e.getMessage());
        if (e.redirectable()) {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("error", e.code());
            q.put("error_description", e.getMessage());
            q.put("state", e.state());
            body.put("location", server.redirectWith(e.redirectUri(), q));
        }
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static ResponseEntity<?> oauthError(OAuthServer.OAuthError e, HttpStatus status) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("error", e.code());
        body.put("error_description", e.getMessage());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
