package com.daquv.quvi.service.approval;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Locale;

/**
 * 바깥 승인 시스템이 낸 결정 하나. {@code outcome} 이 둘 중 하나가 아니면 결정이 아니다 — 침묵·오류·읽을 수 없는 답은 {@link #none()} 이고
 * 승인하지 않는다.
 *
 * @param decidedBy 바깥 시스템이 결정한 사람을 부른 이름 — quvi 계정이 아닐 수 있다
 * @param days      결정이 정한 기간, 정하지 않았으면 null
 */
public record ExternalDecision(Outcome outcome, String decidedBy, Integer days, String note) {

    public enum Outcome { APPROVED, REJECTED, NONE }

    public static ExternalDecision none() {
        return new ExternalDecision(Outcome.NONE, null, null, null);
    }

    /**
     * {@code {decision, approver, days?, note?}} 꼴의 JSON 객체를 읽는다. 객체가 아니거나 {@code decision} 이 두 값 중 하나가 아니거나
     * {@code days} 가 정수가 아니면 {@link #none()} — 읽을 수 없는 일부를 버리고 나머지로 승인하지 않는다.
     */
    static ExternalDecision readFrom(JsonNode body) {
        if (body == null || !body.isObject()) return none();
        Outcome outcome = outcomeOf(body.path("decision"));
        if (outcome == Outcome.NONE) return none();
        JsonNode daysNode = body.path("days");
        Integer days = null;
        if (!daysNode.isMissingNode() && !daysNode.isNull()) {
            if (!daysNode.isIntegralNumber() || !daysNode.canConvertToInt()) return none();
            days = daysNode.intValue();
        }
        return new ExternalDecision(outcome, textOf(body.path("approver")), days, textOf(body.path("note")));
    }

    private static Outcome outcomeOf(JsonNode decision) {
        if (!decision.isTextual()) return Outcome.NONE;
        return switch (decision.asText().strip().toUpperCase(Locale.ROOT)) {
            case "APPROVED" -> Outcome.APPROVED;
            case "REJECTED" -> Outcome.REJECTED;
            default -> Outcome.NONE;
        };
    }

    private static String textOf(JsonNode node) {
        return node.isTextual() ? node.asText() : null;
    }
}
