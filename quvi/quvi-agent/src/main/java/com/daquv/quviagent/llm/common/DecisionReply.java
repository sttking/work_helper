package com.daquv.quviagent.llm.common;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 판정 요청 하나의 답. decoding processor 는 답 자리를 선택지 확률로 채점한 뒤 그 확률을 {@code A=0.1234,B=0.8213} 처럼 글로
 * 적게 한다 — 그래서 gateway 를 거쳐도 그대로 온다. 채점하지 못하면 {@code skipped} 라 적고, processor 가 없는 서버는 아무 글이나
 * 낸다. 모양이 맞지 않으면 모두 skipped 다.
 *
 * @param probabilities 선택지 이름표 → 확률(소수 넷째 자리까지), 이름표 순서. skipped 면 빈 map
 */
public record DecisionReply(boolean skipped, Map<String, Double> probabilities, long elapsedMs) {

    public static DecisionReply parse(JsonNode completion, List<String> labels, long elapsedMs) {
        JsonNode choice = completion.path("choices").path(0);
        // max_tokens 에 걸려 끝난 글은 마지막 숫자가 잘렸을 수 있다(C=0.00) — 읽히더라도 판정이 아니다
        if ("length".equals(choice.path("finish_reason").asText(null))) {
            return new DecisionReply(true, Map.of(), elapsedMs);
        }
        Map<String, Double> probs = spelled(choice.path("text").asText(""), labels);
        return new DecisionReply(probs.isEmpty(), probs, elapsedMs);
    }

    // 이름표 하나라도 빠지거나 숫자가 아니면 채점된 답이 아니다
    static Map<String, Double> spelled(String text, List<String> labels) {
        Map<String, Double> found = new LinkedHashMap<>();
        for (String part : text.trim().split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                return Map.of();
            }
            try {
                found.put(part.substring(0, eq).trim(), Double.parseDouble(part.substring(eq + 1).trim()));
            } catch (NumberFormatException e) {
                return Map.of();
            }
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (String label : labels) {
            Double p = found.get(label);
            if (p == null || p.isNaN()) {
                return Map.of();
            }
            out.put(label, p);
        }
        return out;
    }

    /** 확률이 가장 높은 이름표. skipped 면 null. */
    public String pick() {
        return probabilities.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
                .orElse(null);
    }
}
