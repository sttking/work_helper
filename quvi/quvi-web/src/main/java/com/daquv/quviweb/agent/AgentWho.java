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

/** Who the request's access token names, from {@code GET /api/me} — asked with the request's own headers. */
@Component
public class AgentWho {

    /** {@code userId} is set only for {@link Standing#SIGNED_IN}. */
    public record Who(Standing standing, String userId) {
    }

    public enum Standing { SIGNED_IN, NOT_SIGNED_IN, UNREACHABLE }

    private final AgentProxySettings settings;
    private final ObjectMapper json;
    private final HttpClient client;

    @Autowired
    public AgentWho(AgentProxySettings settings, ObjectMapper json) {
        this.settings = settings;
        this.json = json;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
    }

    public Who of(HttpServletRequest request) {
        if (request.getHeader("Authorization") == null) {
            return new Who(Standing.NOT_SIGNED_IN, null);
        }
        if (settings.agentUrl().isEmpty()) {
            return new Who(Standing.UNREACHABLE, null);
        }
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(settings.agentUrl() + "/api/me"))
                    .timeout(Duration.ofMillis(settings.connectTimeoutMs()))
                    .GET();
            AgentProxyHeaders.copyPersonHeaders(request, builder);
            HttpResponse<byte[]> answer = client.send(builder.header("Accept", "application/json").build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (answer.statusCode() == 401 || answer.statusCode() == 403) {
                return new Who(Standing.NOT_SIGNED_IN, null);
            }
            if (answer.statusCode() != 200) {
                return new Who(Standing.UNREACHABLE, null);
            }
            String id = json.readTree(answer.body()).path("id").asText("");
            return id.isBlank() ? new Who(Standing.NOT_SIGNED_IN, null) : new Who(Standing.SIGNED_IN, id);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Who(Standing.UNREACHABLE, null);
        } catch (Exception e) {
            return new Who(Standing.UNREACHABLE, null);
        }
    }
}
