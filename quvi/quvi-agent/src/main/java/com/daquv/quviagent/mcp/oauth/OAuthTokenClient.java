package com.daquv.quviagent.mcp.oauth;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressHttpException;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 인가 서버의 token·등록 엔드포인트 — token 은 {@code application/x-www-form-urlencoded} POST, 등록(RFC 7591)은 JSON POST. 이
 * quring 은 공개 client 라 비밀을 보내지 않는다. 모든 token 요청은 {@code resource}(RFC 8707, MCP 서버의 주소)를 싣는다.
 */
@Slf4j
public class OAuthTokenClient {

    static final long TIMEOUT_MS = 30_000L;

    // token 엔드포인트의 표준 오류 코드 — RFC 6749 §5.2 와, 모든 요청에 싣는 resource 의 것(RFC 8707).
    private static final Set<String> STANDARD_ERRORS = Set.of("invalid_request", "invalid_client", "invalid_grant",
            "unauthorized_client", "unsupported_grant_type", "invalid_scope", "invalid_target");

    interface Http {
        String postForm(String url, Map<String, String> form) throws IOException;

        String postJson(String url, String body) throws IOException;
    }

    private final Http http;

    public OAuthTokenClient(EgressHttpClient egress) {
        this(new Http() {
            @Override
            public String postForm(String url, Map<String, String> form) throws IOException {
                return egress.postForm(EgressTarget.CUSTOMER_BOUNDARY, url, form, Map.of(),
                        TIMEOUT_MS);
            }

            @Override
            public String postJson(String url, String body) throws IOException {
                return egress.postJson(EgressTarget.CUSTOMER_BOUNDARY, url, body, Map.of(),
                        TIMEOUT_MS);
            }
        });
    }

    OAuthTokenClient(Http http) {
        this.http = http;
    }

    OAuthTokenResponse exchangeCode(String tokenEndpoint, String clientId, String code, String codeVerifier,
                                    String redirectUri, String resource) {
        return exchangeCode(tokenEndpoint, clientId, null, code, codeVerifier, redirectUri, resource);
    }

    OAuthTokenResponse exchangeCode(String tokenEndpoint, String clientId, String clientSecret, String code,
                                    String codeVerifier, String redirectUri, String resource) {
        Map<String, String> form = baseForm(clientId, resource);
        if (clientSecret != null && !clientSecret.isBlank()) {
            form.put("client_secret", clientSecret);
        }
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("code_verifier", codeVerifier);
        form.put("redirect_uri", redirectUri);
        return post(tokenEndpoint, form);
    }

    OAuthTokenResponse refresh(String tokenEndpoint, String clientId, String refreshToken, String resource) {
        return refresh(tokenEndpoint, clientId, null, refreshToken, resource);
    }

    OAuthTokenResponse refresh(String tokenEndpoint, String clientId, String clientSecret, String refreshToken,
                               String resource) {
        Map<String, String> form = baseForm(clientId, resource);
        if (clientSecret != null && !clientSecret.isBlank()) {
            form.put("client_secret", clientSecret);
        }
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refreshToken);
        return post(tokenEndpoint, form);
    }

    public OAuthTokenResponse clientCredentials(String tokenEndpoint, String clientId, String clientSecret,
                                                String scope, String resource) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "client_credentials");
        form.put("client_id", clientId);
        if (clientSecret != null && !clientSecret.isBlank()) {
            form.put("client_secret", clientSecret);
        }
        if (scope != null && !scope.isBlank()) {
            form.put("scope", scope);
        }
        if (resource != null && !resource.isBlank()) {
            form.put("resource", resource);
        }
        return post(tokenEndpoint, form);
    }

    /**
     * Dynamic Client Registration — 공개 client 로 등록하고 받은 {@code client_id} 를 돌려준다.
     *
     * @throws McpClientException 등록이 거절됐거나, 비밀을 쓰는 client 로 등록됐다(이 quring 은 비밀을 쥐지 않는다)
     */
    String register(String registrationEndpoint, Map<String, Object> metadata) {
        JsonNode json;
        try {
            json = JsonMappers.DEFAULT.readTree(http.postJson(registrationEndpoint,
                    JsonMappers.DEFAULT.writeValueAsString(metadata)));
        } catch (IOException e) {
            log.warn("OAuth client 등록 실패 (endpoint={}): {}", registrationEndpoint, e.getClass().getSimpleName());
            throw new McpClientException("OAuth client 등록 실패 — 인가 서버가 등록을 받지 않았습니다", e);
        }
        String clientId = json.path("client_id").asText(null);
        String method = json.path("token_endpoint_auth_method").asText("none");
        if (clientId == null || clientId.isBlank()) {
            throw new McpClientException("OAuth client 등록 응답에 client_id 없음 (endpoint=" + registrationEndpoint + ")");
        }
        if (!"none".equals(method) || json.hasNonNull("client_secret")) {
            throw new McpClientException("인가 서버가 비밀을 쓰는 client 로 등록함 — 공개 client 만 쓴다 (endpoint="
                    + registrationEndpoint + ", method=" + method + ")");
        }
        return clientId;
    }

    private static Map<String, String> baseForm(String clientId, String resource) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", clientId);
        form.put("resource", resource);
        return form;
    }

    private OAuthTokenResponse post(String tokenEndpoint, Map<String, String> form) {
        try {
            String body = http.postForm(tokenEndpoint, form);
            JsonNode json = JsonMappers.DEFAULT.readTree(body == null ? "{}" : body);
            String accessToken = json.path("access_token").asText(null);
            if (accessToken == null) {
                throw new McpClientException("OAuth token 응답에 access_token 없음: " + json.path("error").asText("(unknown)"));
            }
            return new OAuthTokenResponse(accessToken, json.path("refresh_token").asText(null),
                    json.path("expires_in").asLong(3600), json.path("scope").asText(null));
        } catch (McpClientException e) {
            throw e;
        } catch (EgressHttpException http) {
            throw translate(tokenEndpoint, http);
        } catch (Exception e) {
            log.warn("OAuth token 엔드포인트 호출 실패 (endpoint={}): {}", tokenEndpoint, e.toString());
            throw new McpClientException("OAuth token 발급 실패 — 인증 서버에 연결하지 못했습니다", e);
        }
    }

    /**
     * 2xx 밖 가운데 이 사람의 grant 가 죽었다는 것만 거절로 가른다 — 부르는 쪽이 저장한 grant 를 지우는 근거라서다. 표준 오류 코드가
     * 오면 그것이 정한다: {@code invalid_grant} 만 거절이고 {@code invalid_client} 같은 것은 client 쪽 문제다(그것까지 거절로 보면 그
     * 사이 도구를 부른 모든 사람이 grant 를 잃는다). 408·429·5xx 는 일시 장애다.
     */
    static McpClientException translate(String tokenEndpoint, EgressHttpException http) {
        int sc = http.statusCode();
        String error = tokenErrorOf(http.body());
        boolean clientSide = sc >= 400 && sc < 500 && sc != 408 && sc != 429;
        // 표준 코드가 없는 본문({"detail": …}, {"error":"Bad Request"} 같은)은 죽은 refresh 에도 그렇게 오므로 4xx 를 거절로 둔다.
        if (clientSide && (error == null || "invalid_grant".equals(error))) {
            return new OAuthGrantRejectedException("OAuth token 요청 거절 (" + tokenEndpoint + "): HTTP " + sc
                    + (error == null ? "" : ", error=" + error), sc, error, http);
        }
        // 이 글은 도구 결과로 모델에게 갈 수 있다 — 엔드포인트·error 는 로그에만 둔다. 응답 본문은 로그에도 두지 않는다.
        if (clientSide) {
            log.warn("OAuth token 요청이 grant 와 무관한 사유로 거절됨 (endpoint={}, status={}, error={})", tokenEndpoint, sc,
                    error);
            return new McpClientException("OAuth token 발급 실패 — 인증 서버가 요청을 거절했습니다 (HTTP " + sc + ")", http);
        }
        log.warn("OAuth token 엔드포인트 일시 장애 (endpoint={}, status={}, error={})", tokenEndpoint, sc, error);
        return new McpClientException("OAuth token 발급 실패 — 인증 서버가 응답하지 못했습니다 (HTTP " + sc + ")", http);
    }

    /** 본문의 표준 오류 코드 — {@code error} 에 다른 글이 왔으면 null. */
    private static String tokenErrorOf(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode error = JsonMappers.DEFAULT.readTree(body).path("error");
            return error.isTextual() && STANDARD_ERRORS.contains(error.asText()) ? error.asText() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
