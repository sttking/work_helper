package com.daquv.quviagent.trigger;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.Comparator;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 커서 값의 앞뒤 — 견줄 값이 모두 수면 수로, 모두 시각이면 시각으로, 아니면 글로 견준다. 어떻게 견줄지는 한 읽기의 값 모두를 보고 한 번
 * 정한다: 짝마다 정하면 차례가 어긋난다(a &lt; b &lt; c &lt; a).
 */
final class CursorOrder {

    private CursorOrder() {
    }

    static Comparator<JsonNode> of(Collection<JsonNode> values) {
        if (values.stream().allMatch(v -> number(v) != null)) {
            return Comparator.comparing(CursorOrder::number);
        }
        if (values.stream().allMatch(v -> instant(v) != null)) {
            return Comparator.comparing(CursorOrder::instant);
        }
        return Comparator.comparing(JsonNode::asText);
    }

    // 큰 정수 id 를 글로 내는 서버가 많다 — "9" 와 "10" 을 글로 견주면 뒤집힌다.
    private static BigDecimal number(JsonNode value) {
        if (value.isNumber()) {
            return value.decimalValue();
        }
        String text = value.isTextual() ? value.asText() : "";
        return text.length() <= 40 && text.matches("-?\\d+(\\.\\d+)?") ? new BigDecimal(text) : null;
    }

    private static Instant instant(JsonNode value) {
        if (!value.isTextual()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value.asText()).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
