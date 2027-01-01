package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer.AuthorizeRequest;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer.OAuthError;
import com.daquv.quvi.service.sql.access.RequestAttributeWire;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 정방향 서버의 authorization server 엔드포인트.
 *
 * <p>발견({@code /.well-known/*})·client 등록·token 은 MCP client 가 token 없이 부른다. 동의 화면의 뒤
 * ({@code /oauth/authorize/*})는 사람을 이미 확인한 web_quvi 가 그 사람의 이름으로만 부른다 — 보안 설정이 API key 인증으로만
 * 연다.
 *
 * <p>오류 응답은 RFC 6749 §5.2 의 {@code {error, error_description}} 에 그 요청의 {@code errorId} 를 더한 것이다 — 거절(4xx)이라
 * 문장에는 붙이지 않는다.
 */
@Slf4j
@RestController
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpOAuthServerController {

    private final McpOAuthServer server;
    private final McpExternalIssuer externalIssuer;

    @GetMapping(McpOAuthServer.PATH_PROTECTED_RESOURCE)
    public ResponseEntity<Map<String, Object>> protectedResourceRoot() {
        return json(surfaceMetadata(null));
    }

    /** {@code /mcp} — 옛 별칭도 문 하나의 문서를 낸다. */
    @GetMapping(McpOAuthServer.PATH_PROTECTED_RESOURCE + McpServer.ENDPOINT_LEGACY)
    public ResponseEntity<Map<String, Object>> protectedResourceLegacy() {
        return json(surfaceMetadata(McpSurface.ONE));
    }

    @GetMapping(McpOAuthServer.PATH_PROTECTED_RESOURCE + "/mcp/{surface}")
    public ResponseEntity<Map<String, Object>> protectedResource(@PathVariable String surface) {
        if (McpSurface.ONE.getPath().equals("/mcp/" + surface)) {
            return json(surfaceMetadata(McpSurface.ONE));
        }
        return ResponseEntity.notFound().build();
    }

    /**
     * 표면의 protected resource metadata. 신뢰하는 외부 발급자를 설정한 배포는 client 가 그 발급자에서 로그인하게 그 발급자만
     * 광고한다 — QUVI 자신을 함께 광고하면 어떤 client 는 그쪽을 골라 옛 로그인 경로로 간다. 그리고 그 발급자에게 요청할 scope 를
     * {@code scopes_supported} 로 알린다: 이름은 표면의 {@code serverName}({@code quvi-data})이고, realm 의 같은 이름의
     * client scope 가 그 표면의 주소를 audience 로 싣는다 — scope 로 audience 를 가르는 발급자(Keycloak)에서 client 가 이 값을
     * 보고 요청한다. 옛 별칭 {@code /mcp} 도 같은 길이다 — 문 하나의 주소가 resource 하나라 scope 도 하나다.
     *
     * <p>{@code surface} 가 null 이면 배포 주소 자체(모든 표면)의 문서다 — 이 문서만 QUVI 를 가리키면 여기서 발견한 client 가 옛
     * 로그인 경로로 가므로 같은 발급자를 광고하고, scope 는 문 하나의 것이다.
     */
    private Map<String, Object> surfaceMetadata(McpSurface surface) {
        Map<String, Object> metadata = new LinkedHashMap<>(server.protectedResourceMetadata(surface));
        if (externalIssuer.enabled()) {
            metadata.put("authorization_servers", List.of(externalIssuer.issuer()));
            metadata.put("scopes_supported", List.of(McpSurface.ONE.getServerName()));
        }
        return metadata;
    }

    @GetMapping(McpOAuthServer.PATH_AUTHORIZATION_SERVER)
    public ResponseEntity<Map<String, Object>> authorizationServer() {
        return json(server.authorizationServerMetadata());
    }

    @PostMapping(value = McpOAuthServer.PATH_REGISTER, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> register(@RequestBody(required = false) Map<String, Object> request) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                    .body(server.register(request == null ? Map.of() : request));
        } catch (OAuthError e) {
            return error(HttpStatus.BAD_REQUEST, e);
        }
    }

    @PostMapping(value = McpOAuthServer.PATH_TOKEN, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> token(@RequestParam Map<String, String> form,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(server.token(form, authorization).toJson());
        } catch (OAuthError e) {
            HttpStatus status = "invalid_client".equals(e.code()) ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_REQUEST;
            return error(status, e);
        }
    }

    /** RFC 7662 — client 인증이 필요하다. 앞단 proxy 를 켜지 않은 배포에서는 누가 와도 인증이 실패한다. */
    @PostMapping(value = McpOAuthServer.PATH_INTROSPECT, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> introspect(@RequestParam Map<String, String> form,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(server.introspect(form, authorization));
        } catch (OAuthError e) {
            return error(HttpStatus.UNAUTHORIZED, e);
        }
    }

    /**
     * 동의 화면이 그리기 전에 묻는다 — 이 요청이 맞는가, 누구라고 보여 줄까. 오류에 {@code redirect} 가 있으면 화면은 그리지
     * 않고 그 주소로 사람을 돌려보낸다.
     */
    @GetMapping(McpOAuthServer.PATH_AUTHORIZE + "/request")
    public ResponseEntity<Map<String, Object>> authorizeRequest(@RequestParam Map<String, String> params) {
        try {
            AuthorizeRequest request = server.validateAuthorize(params);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("clientName", request.clientName());
            body.put("redirectUri", request.redirectUri());
            body.put("resource", request.resource());
            body.put("resourceName", request.resourceName());
            return ResponseEntity.ok(body);
        } catch (OAuthError e) {
            return authorizeError(params, e);
        }
    }

    /** 사람이 고른 뒤 — 승인이면 code 를, 거절이면 {@code access_denied} 를 싣고 client 로 돌아갈 주소를 낸다. */
    @PostMapping(McpOAuthServer.PATH_AUTHORIZE + "/decision")
    public ResponseEntity<Map<String, Object>> authorizeDecision(@RequestParam Map<String, String> params,
                                                                 HttpServletRequest servletRequest) {
        AuthorizeRequest request;
        try {
            request = server.validateAuthorize(params);
        } catch (OAuthError e) {
            return authorizeError(params, e);
        }
        String userId = AuthContext.getCurrentUserIdOrNull();
        Map<String, String> back = new LinkedHashMap<>();
        if (!"true".equals(params.get("approve"))) {
            back.put("error", "access_denied");
        } else {
            try {
                // 그 사람의 권한 속성 — web_quvi 가 로그인 session 에서 실어 왔다. token 이 이것을 들고 다닌다.
                back.put("code", server.issueCode(userId, request,
                        servletRequest.getHeader(RequestAttributeWire.HEADER)));
                log.info("MCP OAuth: 동의를 받았다 (userId={}, client={})", userId, request.clientName());
            } catch (OAuthError e) {
                back.put("error", e.code());
                back.put("error_description", e.getMessage());
            }
        }
        back.put("state", request.state());
        return ResponseEntity.ok(Map.of("location", server.redirectWith(request.redirectUri(), back)));
    }

    private ResponseEntity<Map<String, Object>> authorizeError(Map<String, String> params, OAuthError e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.code());
        body.put("error_description", e.getMessage());
        putErrorId(body);
        if (e.redirectable() && params.get("redirect_uri") != null) {
            Map<String, String> back = new LinkedHashMap<>();
            back.put("error", e.code());
            back.put("error_description", e.getMessage());
            back.put("state", params.get("state"));
            body.put("location", server.redirectWith(params.get("redirect_uri"), back));
        }
        return ResponseEntity.badRequest().body(body);
    }

    private static ResponseEntity<Map<String, Object>> json(Map<String, Object> body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, OAuthError e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.code());
        body.put("error_description", e.getMessage());
        putErrorId(body);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private static void putErrorId(Map<String, Object> body) {
        String errorId = AgentExceptions.currentReferenceId();
        if (errorId != null) {
            body.put("errorId", errorId);
        }
    }
}
