package com.daquv.quviagent.runtime.tool.websearch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Anthropic Messages API 에 서버 도구 {@code web_search} 를 켜 부른다. 도구 type 은 기본판({@code web_search_20250305}) —
 * 새 판은 최신 모델에서만 받고, Vertex AI 의 Claude 는 기본판만 받는다.
 */
public class ClaudeWebSearchBackend extends HttpSearchBackend {

    static final String TOOL_TYPE = "web_search_20250305";
    private static final String ANTHROPIC_VERSION = "2023-06-01";
    // Messages API 는 max_tokens 가 필수다 — 연결에 상한이 없을 때만 쓴다.
    private static final int FALLBACK_MAX_TOKENS = 4096;

    public ClaudeWebSearchBackend(Connection connection, LlmHttpTransport transport, String model) {
        super(connection, transport, model, ClaudeWebSearchBackend::messagesUrl);
    }

    static String messagesUrl(String url) {
        return WebSearchBackend.serverRoot(url) + "/v1/messages";
    }

    @Override
    public Result search(String query) throws WebSearchException {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", connection.maxTokens() > 0 ? connection.maxTokens() : FALLBACK_MAX_TOKENS);
        body.putArray("messages").addObject().put("role", "user").put("content", query);
        body.putArray("tools").addObject().put("type", TOOL_TYPE).put("name", "web_search");
        Map<String, String> own = new LinkedHashMap<>();
        // 키 없이 서명으로 인증하는 endpoint(Bedrock SigV4)에 빈 x-api-key 를 보내지 않는다
        if (connection.apiKey() != null && !connection.apiKey().isEmpty()) {
            own.put("x-api-key", connection.apiKey());
        }
        own.put("anthropic-version", ANTHROPIC_VERSION);
        return parse(post(messagesUrl(connection.url()), body.toString(), headers(own)));
    }

    static Result parse(JsonNode root) throws WebSearchException {
        requireReply(root, "content");
        StringBuilder answer = new StringBuilder();
        Map<String, Source> sources = new LinkedHashMap<>();
        String searchError = null;
        for (JsonNode block : root.path("content")) {
            String type = block.path("type").asText("");
            if ("text".equals(type)) {
                answer.append(block.path("text").asText(""));
                for (JsonNode c : block.path("citations")) {
                    if (c.hasNonNull("url")) {
                        sources.putIfAbsent(c.get("url").asText(),
                                new Source(c.path("title").asText(null), c.get("url").asText(), null));
                    }
                }
            } else if ("web_search_tool_result".equals(type)) {
                JsonNode content = block.path("content");
                // 성공이면 결과 배열, 실패면 error_code 를 가진 객체 하나다 — HTTP 는 200 이다.
                if (content.isArray()) {
                    for (JsonNode r : content) {
                        if (r.hasNonNull("url")) {
                            sources.putIfAbsent(r.get("url").asText(),
                                    new Source(r.path("title").asText(null), r.get("url").asText(), null));
                        }
                    }
                } else if (content.hasNonNull("error_code")) {
                    searchError = content.get("error_code").asText();
                }
            }
        }
        if (searchError != null && sources.isEmpty()) {
            throw new WebSearchException("web_search error: " + searchError);
        }
        String stop = root.path("stop_reason").asText("");
        // pause_turn 은 서버 도구가 길어 turn 을 끊은 것이고 이어 보내지 않는다 — 찾은 것 없이 멈췄으면 검색이 끝나지 않은
        // 것이지 "찾은 것 없음"이 아니다. 출력 상한에 잘린 것도 아니니 truncated 로 알리지 않는다.
        if ("pause_turn".equals(stop) && sources.isEmpty()) {
            throw new WebSearchException("web_search paused before finding any source");
        }
        boolean truncated = "max_tokens".equals(stop);
        return new Result(answer.toString(), new ArrayList<>(sources.values()), truncated);
    }
}
