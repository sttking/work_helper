package com.daquv.quviagent.runtime.tool.websearch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** OpenAI Responses API 에 도구 {@code web_search} 를 켜 부른다. */
public class OpenAiWebSearchBackend extends HttpSearchBackend {

    public OpenAiWebSearchBackend(Connection connection, LlmHttpTransport transport, String model) {
        super(connection, transport, model, OpenAiWebSearchBackend::responsesUrl);
    }

    static String responsesUrl(String url) {
        return WebSearchBackend.serverRoot(url) + "/v1/responses";
    }

    @Override
    public Result search(String query) throws WebSearchException {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("model", model);
        body.put("input", query);
        body.putArray("tools").addObject().put("type", "web_search");
        if (connection.maxTokens() > 0) {
            body.put("max_output_tokens", connection.maxTokens());
        }
        // 대화 상태를 서버에 남기지 않는다(LLM-I8 과 같은 이유 — 이어 부를 일이 없다).
        body.put("store", false);
        return parse(post(responsesUrl(connection.url()), body.toString(),
                headers(Map.of("Authorization", "Bearer " + connection.apiKey()))));
    }

    static Result parse(JsonNode root) throws WebSearchException {
        requireReply(root, "output");
        if ("failed".equals(root.path("status").asText(""))) {
            throw new WebSearchException("search backend error: response status failed");
        }
        StringBuilder answer = new StringBuilder();
        Map<String, Source> sources = new LinkedHashMap<>();
        boolean searchFailed = false;
        for (JsonNode item : root.path("output")) {
            String type = item.path("type").asText("");
            // 검색 단계만 실패하면 응답 전체는 completed 이고 web_search_call status 로만 알 수 있다.
            if ("web_search_call".equals(type) && "failed".equals(item.path("status").asText(""))) {
                searchFailed = true;
            }
            if (!"message".equals(type)) {
                continue;
            }
            for (JsonNode part : item.path("content")) {
                if (!"output_text".equals(part.path("type").asText(""))) {
                    continue;
                }
                answer.append(part.path("text").asText(""));
                for (JsonNode a : part.path("annotations")) {
                    if ("url_citation".equals(a.path("type").asText("")) && a.hasNonNull("url")) {
                        sources.putIfAbsent(a.get("url").asText(),
                                new Source(a.path("title").asText(null), a.get("url").asText(), null));
                    }
                }
            }
        }
        if (searchFailed && sources.isEmpty()) {
            throw new WebSearchException("web_search error: web_search_call failed");
        }
        boolean truncated = "incomplete".equals(root.path("status").asText(""))
                && "max_output_tokens".equals(root.path("incomplete_details").path("reason").asText(""));
        return new Result(answer.toString(), new ArrayList<>(sources.values()), truncated);
    }
}
