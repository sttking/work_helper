package com.daquv.quvi.service.mcp.webhook;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Webhook 을 Alias 로 고른 곳을 아는 기능이 낸다 — Webhook 상세의 [쓰는 곳] 이 이것들을 모아 그린다. 낸 기능이 없으면
 * 그 탭은 비어 있다.
 */
public interface WebhookUsageSource {

    List<Usage> usagesOf(String alias);

    /**
     * 쓰는 곳 한 줄.
     *
     * @param arguments 사람이 읽는 한 줄(예: {@code threshold_pct=15}). 없으면 null
     * @param lastStatus 마지막으로 보낸 HTTP 상태. 보낸 적 없거나 응답 전에 끝났으면 null
     */
    record Usage(String source, String name, String owner, String arguments, LocalDateTime lastSentAt,
                 Integer lastStatus) {}
}
