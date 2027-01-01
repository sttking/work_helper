package com.daquv.quvi.service.mcp.webhook;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Webhook 본문 템플릿의 자리표시자를 채우는 값.
 *
 * <p>계약: {@code rows} 는 이미 마스킹을 거친 행이어야 한다 — 이 값은 그대로 quvi 밖으로 나간다. null 이면 빈 목록이다.
 * {@code rowCount} 는 {@code rows} 의 길이가 아니라 맞은 행의 수다(행은 잘려 실릴 수 있다).
 * {@code subject}·{@code text} 는 Notification 이 싣는 제목과 글이다 — 다른 기능이면 null 이다.
 */
public record WebhookVariables(String eventName, String subscriptionId, Instant firedAt, int rowCount,
                               List<Map<String, Object>> rows, String subject, String text) {

    public WebhookVariables(String eventName, String subscriptionId, Instant firedAt, int rowCount,
                            List<Map<String, Object>> rows) {
        this(eventName, subscriptionId, firedAt, rowCount, rows, null, null);
    }

    /** [시험 발송] 이 싣는 가짜 값 — 행 자리에 실제 조회 값이 나가지 않는다. */
    public static WebhookVariables sample() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("sample_key", "A-001");
        first.put("sample_amount", 1200);
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("sample_key", "A-002");
        second.put("sample_amount", 860);
        return new WebhookVariables("sample.event", "sample-subscription", Instant.now(), 2, List.of(first, second),
                "[QUVI] sample subject", "sample text\nsecond line");
    }
}
