package com.daquv.quviweb.links;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where quvi-data is. This server holds no key to call it with — a result file link is opened with the signed-in person's
 * own ticket, so quvi-data judges the link as that person. Empty means result file links are not served (the link screen
 * says the server cannot be reached).
 */
@Component
public class ResultFileSettings {

    private final String dataUrl;
    private final Duration connectTimeout;
    private final Duration responseTimeout;

    public ResultFileSettings(
            @Value("${quvi.web.data-url:}") String dataUrl,
            @Value("${quvi.web.data-connect-timeout-ms:5000}") long connectTimeoutMs,
            @Value("${quvi.web.data-response-timeout-ms:300000}") long responseTimeoutMs) {
        String trimmed = dataUrl == null ? "" : dataUrl.trim();
        this.dataUrl = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        this.connectTimeout = Duration.ofMillis(connectTimeoutMs);
        this.responseTimeout = Duration.ofMillis(responseTimeoutMs);
    }

    /** Never ends with a slash; empty when not configured. */
    public String dataUrl() {
        return dataUrl;
    }

    public boolean configured() {
        return !dataUrl.isEmpty();
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration responseTimeout() {
        return responseTimeout;
    }
}
