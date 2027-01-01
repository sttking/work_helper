package com.daquv.quviweb.agent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The ticket a signed-in person opens a result file link with. The sign-in cookie never reaches a {@code /files/...}
 * address, so the screen trades its access token here for a ticket and goes there again with it. The ticket is minted by
 * quring-agent — a token of that person for quvi-data's data surface that lives a minute — and this server only carries it:
 * it signs nothing and keeps nothing, so every instance accepts what another asked for, and the one who judges the ticket
 * is quvi-data.
 */
@Component
public class AgentResultFileTicket {

    /** Why no ticket was handed out. */
    public enum Refusal { NOT_SIGNED_IN, UNREACHABLE, FAILED }

    /** Exactly one of {@code ticket} and {@code refusal} is set. */
    public record Answer(String ticket, Refusal refusal) {
    }

    private static final String AGENT_PATH = "/api/result-file-ticket";

    private final AgentProxySettings settings;
    private final ObjectMapper json;
    private final HttpClient client;

    @Autowired
    public AgentResultFileTicket(AgentProxySettings settings, ObjectMapper json) {
        this.settings = settings;
        this.json = json;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
    }

    /** Asks quring-agent as the request's own person — the request's headers go with it, never a key of this server's. */
    public Answer askFor(HttpServletRequest request) {
        if (request.getHeader("Authorization") == null) {
            return new Answer(null, Refusal.NOT_SIGNED_IN);
        }
        if (settings.agentUrl().isEmpty()) {
            return new Answer(null, Refusal.UNREACHABLE);
        }
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(settings.agentUrl() + AGENT_PATH))
                    .timeout(Duration.ofMillis(settings.connectTimeoutMs()))
                    .POST(HttpRequest.BodyPublishers.noBody());
            AgentProxyHeaders.copyPersonHeaders(request, builder);
            HttpResponse<byte[]> answer = client.send(builder.header("Accept", "application/json").build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            int status = answer.statusCode();
            if (status == 401 || status == 403) {
                return new Answer(null, Refusal.NOT_SIGNED_IN);
            }
            if (status == 502 || status == 503 || status == 504) {
                return new Answer(null, Refusal.UNREACHABLE);
            }
            if (status != 200) {
                return new Answer(null, Refusal.FAILED);
            }
            String ticket = json.readTree(answer.body()).path("ticket").asText("");
            return ticket.isBlank() ? new Answer(null, Refusal.FAILED) : new Answer(ticket, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Answer(null, Refusal.UNREACHABLE);
        } catch (Exception e) {
            return new Answer(null, Refusal.UNREACHABLE);
        }
    }
}
