package com.daquv.quviweb.agent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import com.daquv.quviweb.apps.FirstPaintChoice;
import com.daquv.quviweb.apps.FirstPaintChoiceSource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;

/**
 * A person's screen language and theme, asked of the agent's {@code GET /api/settings} ({@code applied}) with the
 * request's own headers. A request with no {@code Authorization} header — the one identity header the agent reads — is
 * a pre-login screen and is not asked. The agent not answering is not "the person chose nothing": the page is drawn
 * from the deployment's values and, for {@link #RETRY_COOLDOWN}, the agent is not asked again, so an outage does not
 * put one more wait in front of every page.
 */
@Component
public class AgentFirstPaintChoice implements FirstPaintChoiceSource {

    private static final Logger log = LoggerFactory.getLogger(AgentFirstPaintChoice.class);

    // The pause after a failed lookup is web_quvi's (UiLanguageResolver.RETRY_COOLDOWN).
    static final Duration RETRY_COOLDOWN = Duration.ofSeconds(30);

    private final AgentProxySettings settings;
    private final ObjectMapper json;
    private final Clock clock;
    private final HttpClient client;
    private final AtomicLong retryAt = new AtomicLong();

    @Autowired
    public AgentFirstPaintChoice(AgentProxySettings settings, ObjectMapper json) {
        this(settings, json, Clock.systemUTC());
    }

    AgentFirstPaintChoice(AgentProxySettings settings, ObjectMapper json, Clock clock) {
        this.settings = settings;
        this.json = json;
        this.clock = clock;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
    }

    @Override
    public FirstPaintChoice of(HttpServletRequest request) {
        if (settings.agentUrl().isEmpty() || request.getHeader(HttpHeaders.AUTHORIZATION) == null
                || clock.millis() < retryAt.get()) {
            return FirstPaintChoice.NONE;
        }
        try {
            HttpResponse<byte[]> answer = client.send(lookup(request), HttpResponse.BodyHandlers.ofByteArray());
            if (answer.statusCode() == 401) {
                // The agent does not know this token: a person it cannot name, drawn as before login. Not an outage.
                return FirstPaintChoice.NONE;
            }
            if (answer.statusCode() != 200) {
                return failed("answered " + answer.statusCode());
            }
            JsonNode applied = json.readTree(answer.body()).path("applied");
            return new FirstPaintChoice(applied.path("language").asText(null), applied.path("theme").asText(null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed("interrupted");
        } catch (Exception e) {
            return failed(e.getClass().getSimpleName());
        }
    }

    private HttpRequest lookup(HttpServletRequest request) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(settings.agentUrl() + "/api/settings"))
                .timeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .GET();
        AgentProxyHeaders.copyPersonHeaders(request, builder);
        return builder.header("Accept", "application/json").build();
    }

    // A person who chose something else is drawn the deployment's values meanwhile, so this is WARN, not debug.
    private FirstPaintChoice failed(String why) {
        retryAt.set(clock.millis() + RETRY_COOLDOWN.toMillis());
        log.warn("the agent's settings could not be read ({}) — drawing the deployment's values and not asking again for {}s",
                why, RETRY_COOLDOWN.toSeconds());
        return FirstPaintChoice.NONE;
    }
}
