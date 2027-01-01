package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import javax.net.ssl.SSLSession;

import org.junit.jupiter.api.Test;

/**
 * boundary — the usage probe reads an account's 7-day window from the unified rate-limit headers of a one-token message (a
 * throttled 429 carries them too) and its email from the profile, reduces any failure to a status word, and sends the token
 * only as a Bearer header.
 */
class ClaudeUsageProbeTest {

    private static final String SECRET = "sk-ant-oat01-never-in-a-result";

    private record Reply(int status, Map<String, String> headers, String body) {
    }

    private static ClaudeUsageProbe.Http http(Reply messages, Reply profile, List<HttpRequest> seen) {
        return request -> {
            seen.add(request);
            Reply r = request.uri().getPath().contains("profile") ? profile : messages;
            return new Response(request, r);
        };
    }

    @Test
    void aThrottledAnswerStillGivesTheWindowAndTheProfileGivesTheEmail() {
        List<HttpRequest> seen = new ArrayList<>();
        ClaudeUsageProbe.Result result = ClaudeUsageProbe.probe(SECRET, Duration.ofSeconds(5), http(
                new Reply(429, Map.of("anthropic-ratelimit-unified-7d-utilization", "0.987",
                        "anthropic-ratelimit-unified-7d-reset", "1797638400", "anthropic-ratelimit-unified-status", "rejected"), ""),
                new Reply(200, Map.of(), "{\"account\":{\"email_address\":\"Team@Example.com\"}}"), seen));

        assertThat(result.ok()).isTrue();
        assertThat(result.reading().sevenDayUtil()).isEqualTo(99);
        assertThat(result.reading().sevenDayReset()).isEqualTo(Instant.ofEpochSecond(1797638400L));
        assertThat(result.reading().email()).isEqualTo("team@example.com");
        assertThat(seen).allSatisfy(r -> assertThat(r.headers().firstValue("Authorization")).contains("Bearer " + SECRET));
    }

    @Test
    void aSubscriptionWithAFiveHourWindowGivesItBesideTheSevenDayOne() {
        ClaudeUsageProbe.Result result = ClaudeUsageProbe.probe(SECRET, Duration.ofSeconds(5), http(
                new Reply(200, Map.of("anthropic-ratelimit-unified-5h-utilization", "0.25",
                        "anthropic-ratelimit-unified-5h-reset", "1797552000"), ""),
                new Reply(403, Map.of(), ""), new ArrayList<>()));

        assertThat(result.reading().fiveHourUtil()).isEqualTo(25);
        assertThat(result.reading().fiveHourReset()).isEqualTo(Instant.ofEpochSecond(1797552000L));
        assertThat(result.reading().sevenDayUtil()).isNull();
    }

    @Test
    void anAnswerWithoutTheHeadersLeavesTheValuesUnknownNotZero() {
        ClaudeUsageProbe.Result result = ClaudeUsageProbe.probe(SECRET, Duration.ofSeconds(5),
                http(new Reply(200, Map.of(), ""), new Reply(500, Map.of(), ""), new ArrayList<>()));

        assertThat(result.ok()).isTrue();
        assertThat(result.reading().sevenDayUtil()).isNull();
        assertThat(result.reading().sevenDayReset()).isNull();
        assertThat(result.reading().fiveHourUtil()).isNull();
        assertThat(result.reading().fiveHourReset()).isNull();
        assertThat(result.reading().email()).isNull();
    }

    @Test
    void aRefusedTokenAndAnUnreachableServerAreOneWordAndNeverCarryTheToken() {
        ClaudeUsageProbe.Result refused = ClaudeUsageProbe.probe(SECRET, Duration.ofSeconds(5),
                http(new Reply(401, Map.of(), SECRET), null, new ArrayList<>()));
        ClaudeUsageProbe.Result down = ClaudeUsageProbe.probe(SECRET, Duration.ofSeconds(5), request -> {
            throw new IOException("connect " + SECRET);
        });

        assertThat(refused.problem()).isEqualTo("http_401");
        assertThat(down.problem()).isEqualTo("unreachable");
        assertThat(refused.toString() + down).doesNotContain(SECRET);
    }

    private record Response(HttpRequest request, Reply reply) implements HttpResponse<String> {
        @Override
        public int statusCode() {
            return reply.status();
        }

        @Override
        public HttpRequest request() {
            return request;
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(reply.headers().entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> List.of(e.getValue()))), (a, b) -> true);
        }

        @Override
        public String body() {
            return reply.body();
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
