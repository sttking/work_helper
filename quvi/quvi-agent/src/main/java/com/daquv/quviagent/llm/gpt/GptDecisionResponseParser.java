package com.daquv.quviagent.llm.gpt;

import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.llm.common.DecisionAsk;
import com.fasterxml.jackson.databind.JsonNode;

/** OpenAI Decisions API 응답 → 질문 이름 → 선택지 → 확률. 거절({@code refusal})과 모르는 type 은 빠진다. */
class GptDecisionResponseParser {

    Map<String, Map<String, Double>> parse(JsonNode root) {
        Map<String, Map<String, Double>> out = new LinkedHashMap<>();
        for (JsonNode a : root.path("answers")) {
            String name = a.path("name").asText(null);
            if (name == null) {
                continue;
            }
            switch (a.path("type").asText("")) {
                case "predicate" -> {
                    JsonNode p = a.path("probability");
                    if (p.isNumber()) {
                        Map<String, Double> m = new LinkedHashMap<>();
                        m.put(DecisionAsk.TRUE, p.asDouble());
                        m.put(DecisionAsk.FALSE, 1 - p.asDouble());
                        out.put(name, m);
                    }
                }
                case "choice" -> {
                    Map<String, Double> m = new LinkedHashMap<>();
                    for (JsonNode c : a.path("probabilities")) {
                        // value 는 문자열이거나 boolean 이다 — 보낸 선택지 이름과 같은 글로 맞춘다
                        if (c.path("probability").isNumber() && !c.path("value").isMissingNode()) {
                            m.put(c.path("value").asText(), c.path("probability").asDouble());
                        }
                    }
                    if (!m.isEmpty()) {
                        out.put(name, m);
                    }
                }
                default -> {
                }
            }
        }
        return out;
    }
}
