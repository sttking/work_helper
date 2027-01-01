package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import com.daquv.quviagent.llm.egress.EgressTls;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 계정 하나의 5시간·7일 사용률을 읽는다 — 가장 싼 모델에 한 토큰짜리 메시지를 보내고 응답 머리의 통합 한도 값을 읽는다(200 과 429 가 모두 그
 * 머리를 싣는다), 그리고 OAuth 프로필에서 계정의 이메일을 읽는다. 토큰은 이 호출 동안 메모리에만 있고 어떤 필드·로그·예외 문구에도
 * 싣지 않는다 — 실패는 상태 코드나 {@code unreachable} 한 낱말로만 말한다.
 */
public final class ClaudeUsageProbe {

    static final String MESSAGES_URL = "https://api.anthropic.com/v1/messages";
    static final String PROFILE_URL = "https://api.anthropic.com/api/oauth/profile";
    private static final String BODY = "{\"model\":\"claude-haiku-4-5-20251001\",\"max_tokens\":1,"
            + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 읽은 값 — 5시간·7일 사용률(%)과 각 창이 끝나는 때·전체 상태. 모르는 것과 요금제에 없는 창은 null. */
    public record Reading(String email, Integer fiveHourUtil, Instant fiveHourReset, Integer sevenDayUtil,
                          Instant sevenDayReset, String status) {
    }

    /** 읽지 못한 까닭 — {@code http_<상태>} 나 {@code unreachable}. */
    public record Result(Reading reading, String problem) {
        public boolean ok() {
            return reading != null;
        }
    }

    /** 요청을 보내는 곳 — 시험은 여기에 가짜를 둔다. */
    public interface Http {
        HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException;
    }

    private ClaudeUsageProbe() {
    }

    public static Http http(Duration timeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(timeout)
                .sslParameters(EgressTls.verifyingParameters()).build();
        return request -> client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    public static Result probe(String token, Duration timeout, Http http) {
        HttpResponse<String> response;
        try {
            response = http.send(request(MESSAGES_URL, token, timeout).POST(HttpRequest.BodyPublishers.ofString(BODY))
                    .header("content-type", "application/json").build());
        } catch (IOException e) {
            return new Result(null, "unreachable");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(null, "unreachable");
        }
        if (response.statusCode() != 200 && response.statusCode() != 429) {
            return new Result(null, "http_" + response.statusCode());
        }
        String email = email(token, timeout, http).orElse(null);
        return new Result(new Reading(email, percent(header(response, "anthropic-ratelimit-unified-5h-utilization")),
                instant(header(response, "anthropic-ratelimit-unified-5h-reset")),
                percent(header(response, "anthropic-ratelimit-unified-7d-utilization")),
                instant(header(response, "anthropic-ratelimit-unified-7d-reset")),
                header(response, "anthropic-ratelimit-unified-status")), null);
    }

    private static HttpRequest.Builder request(String url, String token, Duration timeout) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(timeout).header("Authorization", "Bearer " + token)
                .header("anthropic-version", "2023-06-01").header("anthropic-beta", "oauth-2025-04-20");
    }

    private static Optional<String> email(String token, Duration timeout, Http http) {
        try {
            HttpResponse<String> response = http.send(request(PROFILE_URL, token, timeout).GET().build());
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            JsonNode account = JSON.readTree(response.body()).path("account");
            String value = account.path("email_address").asText(account.path("email").asText(""));
            return value.isBlank() ? Optional.empty() : Optional.of(value.strip().toLowerCase());
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static String header(HttpResponse<String> response, String name) {
        return response.headers().firstValue(name).filter(v -> !v.isBlank()).orElse(null);
    }

    /** 머리의 0..1 비율 → 퍼센트. 읽을 수 없으면 null. */
    static Integer percent(String value) {
        if (value == null) {
            return null;
        }
        try {
            double ratio = Double.parseDouble(value.strip());
            return Double.isFinite(ratio) ? (int) Math.round(ratio * 100) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 초 단위 epoch → 그 순간. 읽을 수 없으면 null. */
    static Instant instant(String value) {
        if (value == null || !value.strip().matches("\\d{1,12}")) {
            return null;
        }
        return Instant.ofEpochSecond(Long.parseLong(value.strip()));
    }
}
