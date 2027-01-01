package com.daquv.quviagent.runtime.tool.websearch;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.gemini.GeminiUrls;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Gemini 고유 경로({@code :generateContent})에 {@code googleSearch} 를 켜 부른다. */
public class GeminiGoogleSearchBackend extends HttpSearchBackend {

    public GeminiGoogleSearchBackend(Connection connection, LlmHttpTransport transport, String model) {
        super(connection, transport, model, url -> generateContentUrl(url, model));
    }

    static String generateContentUrl(String url, String model) {
        // 모델까지 적힌 주소는 언어모델 호출과 같은 자리다. 나머지는 gateway 의 OpenAI 꼴일 수 있어 서버 뿌리에서 만든다.
        return GeminiUrls.generate(GeminiUrls.writtenModel(url).isPresent() ? url : WebSearchBackend.serverRoot(url), model);
    }

    @Override
    public Result search(String query) throws WebSearchException {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.putArray("contents").addObject().put("role", "user").putArray("parts").addObject().put("text", query);
        body.putArray("tools").addObject().putObject("googleSearch");
        if (connection.maxTokens() > 0) {
            body.putObject("generationConfig").put("maxOutputTokens", connection.maxTokens());
        }
        return parse(post(generateContentUrl(connection.url(), model), body.toString(),
                headers(Map.of("x-goog-api-key", connection.apiKey()))));
    }

    static Result parse(JsonNode root) throws WebSearchException {
        // 질문이 막히면 candidates 없이 이유만 온다.
        String blocked = root.path("promptFeedback").path("blockReason").asText("");
        if (!blocked.isEmpty() && root.path("candidates").isEmpty()) {
            throw new WebSearchException("search backend blocked the question: " + blocked);
        }
        requireReply(root, "candidates");
        JsonNode candidate = root.path("candidates").path(0);
        // 답 하나가 candidate 하나다 — 빈 배열은 빈 답이 아니라 답이 없는 것이다.
        if (candidate.isMissingNode()) {
            throw new WebSearchException("The search backend returned no reply");
        }
        StringBuilder answer = new StringBuilder();
        for (JsonNode p : candidate.path("content").path("parts")) {
            // thinking 이 켜진 모델은 생각을 thought:true part 로 함께 준다 — 답이 아니다.
            if (!p.path("thought").asBoolean(false) && p.hasNonNull("text")) {
                answer.append(p.get("text").asText());
            }
        }
        List<Source> sources = new ArrayList<>();
        for (JsonNode chunk : candidate.path("groundingMetadata").path("groundingChunks")) {
            JsonNode web = chunk.path("web");
            if (web.hasNonNull("uri")) {
                sources.add(new Source(web.path("title").asText(null), web.get("uri").asText(), null));
            }
        }
        boolean truncated = "MAX_TOKENS".equals(candidate.path("finishReason").asText(null));
        return new Result(answer.toString(), sources, truncated);
    }
}
