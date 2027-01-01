package com.daquv.quviagent.llm.gemini;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.llm.common.DecisionAsk;
import com.fasterxml.jackson.databind.JsonNode;

/** Gemini Decisions API 응답({@code answers} 가 질문 이름 → 답) → 질문 이름 → 선택지 → 확률. 모르는 type 은 빠진다. */
class GeminiDecisionResponseParser {

    Map<String, Map<String, Double>> parse(JsonNode root) {
        Map<String, Map<String, Double>> out = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> answers = root.path("answers").fields();
        while (answers.hasNext()) {
            Map.Entry<String, JsonNode> e = answers.next();
            JsonNode a = e.getValue();
            switch (a.path("type").asText("")) {
                case "noul" -> {
                    JsonNode p = a.path("noul");
                    if (p.isNumber()) {
                        Map<String, Double> m = new LinkedHashMap<>();
                        m.put(DecisionAsk.TRUE, p.asDouble());
                        m.put(DecisionAsk.FALSE, 1 - p.asDouble());
                        out.put(e.getKey(), m);
                    }
                }
                case "choice" -> {
                    Map<String, Double> m = new LinkedHashMap<>();
                    a.path("probabilities").fields().forEachRemaining(c -> {
                        if (c.getValue().isNumber()) {
                            m.put(c.getKey(), c.getValue().asDouble());
                        }
                    });
                    if (!m.isEmpty()) {
                        out.put(e.getKey(), m);
                    }
                }
                default -> {
                }
            }
        }
        return out;
    }
}
