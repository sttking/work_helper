package com.daquv.quvi.service.mcp.webhook;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.List;

/** Webhook 의 [쓰는 곳] — 그것을 아는 기능들이 낸 줄을 모은다. */
@Service
@RequiredArgsConstructor
public class WebhookUsages {

    private final ObjectProvider<WebhookUsageSource> sources;

    public List<WebhookUsageSource.Usage> of(String alias) {
        return sources.orderedStream().flatMap(s -> s.usagesOf(alias).stream()).toList();
    }
}
