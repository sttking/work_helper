package com.daquv.quviweb.agent;

import java.net.URI;
import java.net.URISyntaxException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

/**
 * Where {@code /api/**} goes and how long this hop waits. The defaults are the web_quvi→quvi hop's own
 * ({@code app.http.connect-timeout-ms}, {@code app.http.response-timeout-minutes}, {@code app.quvibot.sse.upstream-silence-timeout-ms}) and its
 * largest request ({@code spring.servlet.multipart.max-request-size}) — no figure here is new.
 */
@Component
public class AgentProxySettings {

    private final String agentUrl;
    private final long maxRequestBytes;
    private final long connectTimeoutMs;
    private final long responseTimeoutMs;
    private final long streamSilenceTimeoutMs;

    public AgentProxySettings(
            @Value("${quvi.web.agent-url:}") String agentUrl,
            @Value("${quvi.web.agent-max-request-size:15MB}") DataSize maxRequestSize,
            @Value("${quvi.web.agent-connect-timeout-ms:5000}") long connectTimeoutMs,
            @Value("${quvi.web.agent-response-timeout-ms:300000}") long responseTimeoutMs,
            @Value("${quvi.web.agent-stream-silence-timeout-ms:45000}") long streamSilenceTimeoutMs) {
        this.agentUrl = normalize(agentUrl);
        this.maxRequestBytes = maxRequestSize.toBytes();
        this.connectTimeoutMs = connectTimeoutMs;
        this.responseTimeoutMs = responseTimeoutMs;
        this.streamSilenceTimeoutMs = streamSilenceTimeoutMs;
    }

    /** Empty when no agent is configured; never ends with a slash. */
    public String agentUrl() {
        return agentUrl;
    }

    public long maxRequestBytes() {
        return maxRequestBytes;
    }

    public long connectTimeoutMs() {
        return connectTimeoutMs;
    }

    /** The longest the agent may stay silent before it answers, and between two reads of a non-stream body. */
    public long responseTimeoutMs() {
        return responseTimeoutMs;
    }

    /** The longest an event stream may stay silent — the agent's {@code ping} events keep it alive. */
    public long streamSilenceTimeoutMs() {
        return streamSilenceTimeoutMs;
    }

    private static String normalize(String configured) {
        String trimmed = configured == null ? "" : configured.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String base = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        try {
            URI uri = new URI(base);
            boolean httpScheme = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
            if (httpScheme && uri.getHost() != null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getRawUserInfo() == null) {
                return base;
            }
        } catch (URISyntaxException e) {
            // falls through to the refusal below
        }
        throw new IllegalArgumentException("quvi.web.agent-url must be an http(s) address such as http://agent:8040, got: " + configured);
    }
}
