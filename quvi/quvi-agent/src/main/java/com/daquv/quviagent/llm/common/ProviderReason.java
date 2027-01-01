package com.daquv.quviagent.llm.common;

import com.fasterxml.jackson.databind.JsonNode;

import com.daquv.quviagent.support.JsonMappers;

/**
 * provider 가 요청을 거절하며(400·404 처럼 요청이 틀린 4xx) 적은 사유 한 줄 — 화면 오류에 싣는다. 인증·한도·시간 초과는 싣지 않는다.
 *
 * <p>함정: 응답 본문 전체를 싣지 않는다. 본문에는 요청 내용이 되울려 오기도 하고 키가 섞이기도 한다 — 오류 객체의
 * {@code message} 한 줄만 꺼내 키·경로를 가리고 길이를 자른다. 그 모양이 아니면(HTML·평문) 싣지 않는다.
 */
public final class ProviderReason {

    static final int MAX_CHARS = 200;

    private ProviderReason() {
    }

    /** @param throwable cause chain 을 훑는다 — 사유가 없거나 4xx 가 아니면 null */
    public static String of(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof LlmHttpException http) {
                int status = http.getStatusCode();
                // 인증·한도·시간 초과는 따로 정해진 문구가 있고, 인증 거절은 키 조각을 되풀이하기도 한다 — 사유를 싣지 않는다
                boolean ownNotice = status == 401 || status == 403 || status == 408 || status == 429;
                return status >= 400 && status < 500 && !ownNotice ? fromBody(http.getResponseBody()) : null;
            }
        }
        return null;
    }

    static String fromBody(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = JsonMappers.DEFAULT.readTree(body);
            // Gemini 의 스트림 오류는 객체를 배열로 감싸 보낸다
            JsonNode error = (root.isArray() && !root.isEmpty() ? root.get(0) : root).path("error");
            String message = error.isTextual() ? error.asText() : error.path("message").asText(null);
            if (message == null || message.isBlank()) {
                return null;
            }
            String line = LlmFailures.redactPaths(LlmFailures.redactKeys(message.strip().lines().findFirst().orElse("")))
                    .strip();
            if (line.isEmpty()) {
                return null;
            }
            return line.length() <= MAX_CHARS ? line : line.substring(0, MAX_CHARS - 1) + "…";
        } catch (Exception notJson) {
            return null;
        }
    }
}
