package com.daquv.quviweb.agent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviweb.apps.Branding;
import com.daquv.quviweb.apps.BrandingSource;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The branding, asked of the agent's {@code GET /api/branding} at most once per {@link #FRESH}. While the agent does not
 * answer, the last one read stands: a customer's name must not turn into the product's own because of an outage.
 */
@Component
public class AgentBranding implements BrandingSource {

    private static final Logger log = LoggerFactory.getLogger(AgentBranding.class);

    static final Duration FRESH = Duration.ofSeconds(5);
    static final Duration RETRY_COOLDOWN = Duration.ofSeconds(30);

    private final AgentProxySettings settings;
    private final ObjectMapper json;
    private final Clock clock;
    private final HttpClient client;
    private volatile Branding last = Branding.NONE;
    private volatile long askAgainAt;

    @Autowired
    public AgentBranding(AgentProxySettings settings, ObjectMapper json) {
        this(settings, json, Clock.systemUTC());
    }

    AgentBranding(AgentProxySettings settings, ObjectMapper json, Clock clock) {
        this.settings = settings;
        this.json = json.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.clock = clock;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
    }

    @Override
    public Branding current() {
        if (settings.agentUrl().isEmpty() || clock.millis() < askAgainAt) {
            return last;
        }
        // Set before asking, so that the pages opened meanwhile do not each ask too.
        askAgainAt = clock.millis() + FRESH.toMillis();
        try {
            HttpResponse<byte[]> answer = client.send(HttpRequest.newBuilder(URI.create(settings.agentUrl() + "/api/branding"))
                    .timeout(Duration.ofMillis(settings.connectTimeoutMs())).header("Accept", "application/json").GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (answer.statusCode() != 200) {
                return failed("answered " + answer.statusCode());
            }
            last = json.readValue(answer.body(), Branding.class);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed("interrupted");
        } catch (Exception e) {
            return failed(e.getClass().getSimpleName());
        }
        return last;
    }

    private Branding failed(String why) {
        askAgainAt = clock.millis() + RETRY_COOLDOWN.toMillis();
        log.warn("the product's name and look could not be read ({}) — keeping the last read and not asking again for {}s",
                why, RETRY_COOLDOWN.toSeconds());
        return last;
    }
}
