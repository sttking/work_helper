package com.daquv.quviweb.logship;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Settings of the road that pushes this server's own log to quring-agent, where GetAgentLog reads it. The address is the one the
 * conversation API already goes to ({@code quvi.web.agent-url}); the key is one the two quring servers share
 * ({@code quvi.web.log-ship.key}, quring-agent's {@code quvi.agent.ops.web-log-key}) — not quvi-data's call key, which this
 * road never touches. Both must be set to switch it on — with either empty there is no push and no line is even built. The key
 * never goes into a log or a response.
 */
@Component
public class LogShipSettings {

    private final String url;
    private final String key;
    private final int batchSize;
    private final Duration interval;
    private final Duration pushTimeout;

    public LogShipSettings(
            @Value("${quvi.web.agent-url:}") String url,
            @Value("${quvi.web.log-ship.key:}") String key,
            @Value("${quvi.web.log-ship.batch-size:500}") int batchSize,
            @Value("${quvi.web.log-ship.interval-ms:5000}") long intervalMs,
            @Value("${quvi.web.log-ship.push-timeout-ms:5000}") long pushTimeoutMs) {
        String trimmed = url == null ? "" : url.trim();
        this.url = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        this.key = key == null ? "" : key.trim();
        this.batchSize = batchSize;
        this.interval = Duration.ofMillis(intervalMs);
        this.pushTimeout = Duration.ofMillis(pushTimeoutMs);
    }

    /** The appender and the push thread use the same test — if they differed, a queue nobody drains would fill. */
    static boolean on(String url, String key) {
        return notBlank(url) && notBlank(key);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    public boolean enabled() {
        return on(url, key);
    }

    /** Never ends with a slash. */
    String url() {
        return url;
    }

    String key() {
        return key;
    }

    int batchSize() {
        return batchSize;
    }

    Duration interval() {
        return interval;
    }

    Duration pushTimeout() {
        return pushTimeout;
    }
}
