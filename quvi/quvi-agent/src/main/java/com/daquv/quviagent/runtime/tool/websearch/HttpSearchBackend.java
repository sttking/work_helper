package com.daquv.quviagent.runtime.tool.websearch;

import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmHttpClient;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/** 모델 내장 검색을 HTTP 한 번으로 부르는 백엔드의 공통 — 보내기와 실패를 {@link WebSearchException} 으로 바꾸기. */
abstract class HttpSearchBackend implements WebSearchBackend {

    private final LlmHttpClient httpClient;
    protected final Connection connection;
    protected final String model;

    /** @param endpoint 적힌 서버 주소 하나 → 이 백엔드가 부를 endpoint. 다음 서버의 endpoint 도 이것으로 만든다 */
    HttpSearchBackend(Connection connection, LlmHttpTransport transport, String model, UnaryOperator<String> endpoint) {
        // 시간은 vLLM client 와 같다 — 검색은 모델 호출 한 번이라 따로 둘 이유가 없다.
        this.httpClient = new LlmHttpClient(transport, LlmHttpClient.Options.DEFAULT
                .withVersion(HttpClient.Version.HTTP_1_1).withByteArrayBody().withInsecureTls(connection.insecureTls()),
                connection.signer()).withEndpoints(connection.servers(), List.of(endpoint));
        this.connection = connection;
        this.model = model;
    }

    /**
     * 이 백엔드의 헤더(키·버전) 위에 운영자 헤더를 얹는다 — 같은 이름(대소문자 무시)이면 운영자 값이 그 자리를 차지한다. 키가
     * 자격 항목의 {@code headers} 에만 있는 gateway 는 그래야 빈 Bearer 대신 그 키를 받는다.
     */
    protected Map<String, String> headers(Map<String, String> own) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.putAll(own);
        if (connection.headers() != null) {
            connection.headers().forEach((name, value) -> CustomHeaders.put(h, name, value));
        }
        return h;
    }

    protected JsonNode post(String url, String body, Map<String, String> headers) throws WebSearchException {
        String raw;
        try {
            raw = httpClient.post(url, body, headers);
        } catch (LlmHttpException e) {
            throw new WebSearchException("HTTP " + e.getStatusCode() + ": " + errorMessage(e.getResponseBody()), e);
        } catch (LlmException e) {
            throw new WebSearchException(e.getMessage(), e);
        } catch (RuntimeException e) {
            // LlmHttpClient 가 분류하지 못한 전송 실패(인증서 검증 거절 등)도 서버에 닿지 못한 검색이다 — 내부 오류로 새지 않게 한다.
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new WebSearchException(e.getMessage() + ": " + cause, e);
        }
        try {
            return JsonMappers.DEFAULT.readTree(raw);
        } catch (Exception e) {
            throw new WebSearchException("Unreadable response from the search backend", e);
        }
    }

    /**
     * HTTP 200 이어도 응답 전체가 오류이거나(gateway 는 공급자 오류를 200 으로 감싸 보내기도 한다) 답이 놓이는 배열이 없으면 검색은
     * 돌지 않은 것이다 — 빈 결과로 읽기 전에 거른다. 배열이 비어 있기만 한 것은 거르지 않는다.
     */
    static void requireReply(JsonNode root, String replyField) throws WebSearchException {
        // 성공한 OpenAI 응답은 "error":null 을 함께 준다.
        if (root.hasNonNull("error")) {
            throw new WebSearchException("search backend error: " + errorMessage(root.toString()));
        }
        if (!root.path(replyField).isArray()) {
            throw new WebSearchException("The search backend returned no reply");
        }
    }

    // 세 공급자 모두 오류를 {"error":{"message":…}} 로 준다.
    static String errorMessage(String responseBody) {
        if (responseBody == null) {
            return "";
        }
        try {
            String m = JsonMappers.DEFAULT.readTree(responseBody).path("error").path("message").asText(null);
            if (m != null) {
                return m;
            }
        } catch (Exception ignored) {
            // JSON 이 아닌 오류 본문(proxy 의 HTML 등)은 앞부분만 그대로 넘긴다.
        }
        return responseBody.length() > 300 ? responseBody.substring(0, 300) : responseBody;
    }
}
