package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OAuth 2.1 token 엔드포인트 호출 — 모두 {@code application/x-www-form-urlencoded} POST.
 *
 * <p>{@code tokenExchange} 만 RFC 8693 (federated login 토큰 → MCP Server용 토큰)이고 나머지는 표준
 * grant 다.
 *
 * 모든 요청에 {@code resource}(RFC 8707, MCP Server canonical URI)를 실어 audience 를 바인딩한다.
 * transport 는 단일 egress {@link EgressHttpClient} 경유.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuthTokenClient {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String GRANT_TOKEN_EXCHANGE = "urn:ietf:params:oauth:grant-type:token-exchange";
    private static final String TOKEN_TYPE_ACCESS = "urn:ietf:params:oauth:token-type:access_token";

    private final EgressHttpClient egress;

    @Value("${app.mcp.response-timeout-ms:30000}")
    private long timeoutMs;

    public OAuthTokenResponse exchangeCode(String tokenEndpoint, String clientId, String clientSecret,
                                           String code, String codeVerifier, String redirectUri, String resource) {
        Map<String, String> form = baseForm(clientId, clientSecret, resource);
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("code_verifier", codeVerifier);
        form.put("redirect_uri", redirectUri);
        return post(tokenEndpoint, form);
    }

    public OAuthTokenResponse refresh(String tokenEndpoint, String clientId, String clientSecret,
                                      String refreshToken, String resource) {
        Map<String, String> form = baseForm(clientId, clientSecret, resource);
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refreshToken);
        return post(tokenEndpoint, form);
    }

    /** RFC 8693 token exchange — subjectToken(사용자 IdP 토큰)을 MCP Server용 토큰으로 교환. */
    public OAuthTokenResponse tokenExchange(String tokenEndpoint, String clientId, String clientSecret,
                                            String subjectToken, String resource, String scope) {
        Map<String, String> form = baseForm(clientId, clientSecret, resource);
        form.put("grant_type", GRANT_TOKEN_EXCHANGE);
        form.put("subject_token", subjectToken);
        form.put("subject_token_type", TOKEN_TYPE_ACCESS);
        if (scope != null && !scope.isBlank()) {
            form.put("scope", scope);
        }
        return post(tokenEndpoint, form);
    }

    private Map<String, String> baseForm(String clientId, String clientSecret, String resource) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", clientId);
        if (clientSecret != null && !clientSecret.isBlank()) {
            form.put("client_secret", clientSecret);
        }
        if (resource != null && !resource.isBlank()) {
            form.put("resource", resource); // RFC 8707 audience binding
        }
        return form;
    }

    private OAuthTokenResponse post(String tokenEndpoint, Map<String, String> form) {
        try {
            String body = egress.postForm(EgressTarget.CUSTOMER_BOUNDARY, tokenEndpoint, form, null, timeoutMs);
            JsonNode json = MAPPER.readTree(body == null ? "{}" : body);
            String accessToken = json.path("access_token").asText(null);
            if (accessToken == null) {
                throw new McpToolClient.McpClientException(
                        "OAuth token 응답에 access_token 없음: " + json.path("error").asText("(unknown)"));
            }
            return new OAuthTokenResponse(
                    accessToken,
                    json.path("refresh_token").asText(null),
                    json.path("expires_in").asLong(3600),
                    json.path("scope").asText(null));
        } catch (McpToolClient.McpClientException e) {
            throw e;
        } catch (EgressHttpException http) {
            throw translate(tokenEndpoint, http);
        } catch (Exception e) {
            log.warn("OAuth token 엔드포인트 호출 실패 (endpoint={}): {}", tokenEndpoint, e.toString());
            throw new McpToolClient.McpClientException("OAuth token 발급 실패 — 인증 서버에 연결하지 못했습니다", e);
        }
    }

    /**
     * 비-2xx 가운데 <b>이 사람의 grant 가 죽었다</b>는 것만 거절로 가른다 — 호출자가 저장된 grant 를 폐기하는 근거라서다.
     * 표준 error 코드가 오면 그것이 정한다: {@code invalid_grant}(RFC 6749 §5.2) 만 거절이고, {@code invalid_client}·
     * {@code unauthorized_client}·{@code unsupported_grant_type}·{@code invalid_scope}·{@code invalid_request} 는 MCP Server
     * 설정 쪽 잘못이다(예: AS 에서 secret 을 돌렸는데 QUVI 에 아직 옛 것). 그것까지 거절로 보면 그 사이 도구를 부른 모든 사람이
     * grant 를 잃고 다시 동의해야 한다. 408·429·5xx 는 일시 장애다.
     */
    static McpToolClient.McpClientException translate(String tokenEndpoint, EgressHttpException http) {
        int sc = http.statusCode();
        String error = tokenErrorOf(http.body());
        boolean clientSide = sc >= 400 && sc < 500 && sc != 408 && sc != 429;
        // 표준 코드가 없는 본문(q-play 의 {"detail": …} 같은)은 죽은 refresh 에도 그렇게 오므로 4xx 를 거절로 둔다.
        boolean rejected = clientSide && (error == null || "invalid_grant".equals(error));
        if (rejected) {
            return new OAuthGrantRejectedException(
                    "OAuth token 요청 거절 (" + tokenEndpoint + "): HTTP " + sc + (error == null ? "" : ", error=" + error),
                    sc, error, http);
        }
        // 이 메시지는 McpToolHandler 를 거쳐 tool-result 로 모델에 가고 답에 옮겨질 수 있다 — endpoint·error 는 log 에만 둔다.
        // AS 응답 body 는 log 에도 두지 않는다: 보낸 refresh_token 을 되풀어 적는 AS 가 있다.
        if (clientSide) {
            log.warn("OAuth token 요청이 grant 와 무관한 사유로 거절됨 — MCP Server 의 OAuth 설정을 확인 (endpoint={}, status={}, error={})",
                    tokenEndpoint, sc, error);
            return new McpToolClient.McpClientException(
                    "OAuth token 발급 실패 — 인증 서버가 요청을 거절했습니다 (HTTP " + sc + ")", http);
        }
        log.warn("OAuth token 엔드포인트 일시 장애 (endpoint={}, status={}, error={})", tokenEndpoint, sc, error);
        return new McpToolClient.McpClientException(
                "OAuth token 발급 실패 — 인증 서버가 응답하지 못했습니다 (HTTP " + sc + ")", http);
    }

    private static String tokenErrorOf(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            JsonNode error = MAPPER.readTree(body).path("error");
            return error.isTextual() ? error.asText() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
