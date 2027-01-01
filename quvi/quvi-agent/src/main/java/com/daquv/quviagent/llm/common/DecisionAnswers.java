package com.daquv.quviagent.llm.common;

import java.util.Map;

/**
 * {@link DecisionAsk} 의 답 — 질문 이름 → 선택지 → 확률. YES_NO 는 {@code true}·{@code false} 둘이다. provider 가 거절했거나 답하지
 * 않은 질문은 없다 — 받은 쪽이 빠진 질문을 판정하지 못한 것으로 다룬다.
 */
public record DecisionAnswers(Map<String, Map<String, Double>> byQuestion, long elapsedMs) {

    public Map<String, Double> of(String question) {
        return byQuestion.get(question);
    }

    /** 그 질문에서 확률이 가장 높은 선택지. 답이 없으면 null. */
    public String pick(String question) {
        Map<String, Double> p = byQuestion.get(question);
        return p == null ? null
                : p.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }
}
