package com.daquv.quviagent.credential;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import javax.net.ssl.SSLSession;

import com.daquv.quviagent.adapter.claude.ClaudeUsageProbe;

/** One reading of the pool's Claude accounts with the 7-day usage a test names, and what the app does on it. */
public final class FullAccount {

    private FullAccount() {
    }

    /** @param ratioByToken an account's token → the 0..1 ratio its 7-day window reads */
    public static void read(OrchestratorAccounts accounts, Map<String, String> ratioByToken) {
        read(accounts, ratioByToken, FullAccountNotices.NONE);
    }

    /** @param notices what tells the System Admins, of the instance that reads */
    public static void read(OrchestratorAccounts accounts, Map<String, String> ratioByToken, FullAccountNotices notices) {
        ClaudeUsageProbe.Http http = request -> new Reply(request, request.uri().getPath().contains("profile") ? Map.of()
                : Map.of("anthropic-ratelimit-unified-7d-utilization",
                        ratioByToken.get(request.headers().firstValue("Authorization").orElse("").replace("Bearer ", "")),
                        "anthropic-ratelimit-unified-7d-reset",
                        Long.toString(Instant.now().plusSeconds(86_400).getEpochSecond())));
        ClaudeUsage usage = new ClaudeUsage(accounts, http, Duration.ofSeconds(5), Clock.systemUTC(), true);
        usage.notices(notices);
        accounts.usage(usage::of);
        usage.poll();
    }

    private record Reply(HttpRequest request, Map<String, String> headerMap) implements HttpResponse<String> {
        @Override
        public int statusCode() {
            return 200;
        }

        @Override
        public String body() {
            return "";
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(headerMap.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                    e -> List.of(e.getValue()))), (a, b) -> true);
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
