package com.daquv.quvi.service.tooltuning;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link ToolResponse} 봉투를 규칙대로 고친다. 봉투 뒤에 이어 붙은 꼬리({@code errorWithVerbatim}·{@code followedBy})는
 * 그대로 두고, 봉투가 아닌 응답(MCP 가 준 원문 등)은 건드리지 않는다.
 */
final class ResponseRewriter {

    private static final String ENVELOPE_PREFIX = "{\"success\":";

    private ResponseRewriter() {}

    record Result(String response, List<String> appliedRuleIds) {}

    static Result apply(List<ResponseRule> rules, String tool, String response) {
        if (rules.isEmpty() || response == null || !response.startsWith(ENVELOPE_PREFIX)) {
            return new Result(response, List.of());
        }
        List<ResponseRule> forTool = rules.stream().filter(r -> r.tool().equalsIgnoreCase(tool)).toList();
        if (forTool.isEmpty()) {
            return new Result(response, List.of());
        }
        try (JsonParser parser = JsonMappers.DEFAULT.createParser(response)) {
            JsonNode envelope = parser.readValueAsTree();
            String tail = response.substring((int) parser.getCurrentLocation().getCharOffset());
            return envelope.path("success").asBoolean(false)
                    ? onSuccess(forTool, response)
                    : onError(forTool, envelope, tail, response);
        } catch (Exception e) {
            // 모양이 깨진 응답을 규칙이 더 깨뜨리지 않는다 — 원문 그대로 모델에 간다.
            return new Result(response, List.of());
        }
    }

    private static Result onSuccess(List<ResponseRule> rules, String response) {
        StringBuilder out = new StringBuilder(response);
        List<String> applied = new ArrayList<>();
        for (ResponseRule rule : rules) {
            if (!rule.forSuccess()) continue;
            out.append("\n\n").append(rule.text());
            applied.add(rule.id());
        }
        return new Result(out.toString(), applied);
    }

    private static Result onError(List<ResponseRule> rules, JsonNode envelope, String tail, String response) {
        JsonNode error = envelope.path("error");
        if (!(error instanceof ObjectNode errorObject)) {
            return new Result(response, List.of());
        }
        String code = errorObject.path("code").asText("");
        String original = errorObject.path("message").asText("");
        String message = original;
        List<String> applied = new ArrayList<>();
        for (ResponseRule rule : rules) {
            if (rule.forSuccess() || !rule.code().equals(code)) continue;
            // 문구 조건은 늘 원래 문구에 대고 본다 — 앞 규칙이 바꾼 문구에 기대면 규칙 순서가 의미를 바꾼다.
            if (rule.contains() != null && !rule.contains().isEmpty() && !original.contains(rule.contains())) continue;
            message = rule.mode() == ResponseRule.Mode.REPLACE ? rule.text() : message + " " + rule.text();
            applied.add(rule.id());
        }
        if (applied.isEmpty()) {
            return new Result(response, List.of());
        }
        errorObject.put("message", message);
        try {
            return new Result(JsonMappers.DEFAULT.writeValueAsString(envelope) + tail, applied);
        } catch (Exception e) {
            return new Result(response, List.of());
        }
    }
}
