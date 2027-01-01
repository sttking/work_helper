package com.daquv.quviagent.llm.auth;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.daquv.quviagent.llm.common.LlmAuthenticationException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmTimeoutException;
import com.daquv.quviagent.llm.common.LlmErrorTaxonomy;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Entra ID access token 의 발급·캐시. 서비스 주체 하나당 토큰 하나를 쥐고, 만료가 가까워지면 다음 요청이 새로 받는다.
 * 프로세스에 하나({@link com.daquv.quviagent.llm.common.LlmHttpTransport} 가 쥔다)여야 한다 — {@code LlmClient} 는 호출마다
 * 새로 만들어져 client 에 두면 질문마다 토큰을 다시 받는다.
 *
 * <p>thread-safe. 같은 서비스 주체의 동시 요청은 발급을 한 번만 기다린다.
 */
@Slf4j
public class EntraTokenSource {

    // 발급 직후 쓰기 시작한 긴 stream 이 도중에 만료되지 않을 만큼 앞당긴다. Entra 토큰 수명은 60~90분이다.
    static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);
    private static final Duration TOKEN_REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final String PROVIDER = "Entra ID";

    private final Supplier<HttpClient> httpClient;
    private final Clock clock;
    private final ConcurrentMap<EntraIdCredential, Slot> slots = new ConcurrentHashMap<>();

    public EntraTokenSource(Supplier<HttpClient> httpClient, Clock clock) {
        this.httpClient = httpClient;
        this.clock = clock;
    }

    /** 유효한 access token. 발급이 실패하면 {@link LlmException} — 400·401·403 은 설정 문제라 재시도하지 않는다. */
    public String token(EntraIdCredential credential) {
        return slots.computeIfAbsent(credential, c -> new Slot()).get(credential);
    }

    private final class Slot {
        private String token;
        private Instant refreshAt = Instant.MIN;

        synchronized String get(EntraIdCredential credential) {
            if (token == null || !clock.instant().isBefore(refreshAt)) {
                issue(credential);
            }
            return token;
        }

        private void issue(EntraIdCredential credential) {
            Instant requestedAt = clock.instant();
            JsonNode body = requestToken(credential);
            String accessToken = body.path("access_token").asText("");
            long expiresIn = body.path("expires_in").asLong(0);
            if (accessToken.isEmpty() || expiresIn <= 0) {
                throw new IllegalStateException("Entra ID 토큰 응답에 access_token·expires_in 이 없습니다");
            }
            token = accessToken;
            refreshAt = requestedAt.plusSeconds(expiresIn).minus(REFRESH_MARGIN);
            log.info("Entra ID access token 발급 (tenant={}, client={}, expires_in={}s)",
                    credential.tenantId(), credential.clientId(), expiresIn);
        }
    }

    private JsonNode requestToken(EntraIdCredential credential) {
        String url = credential.authorityHost() + "/" + credential.tenantId() + "/oauth2/v2.0/token";
        String form = form(Map.of(
                "grant_type", "client_credentials",
                "client_id", credential.clientId(),
                "client_secret", credential.clientSecret(),
                "scope", credential.scope()));
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(TOKEN_REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            HttpResponse<String> response = httpClient.get().send(request, HttpResponse.BodyHandlers.ofString());
            int sc = response.statusCode();
            if (sc >= 200 && sc < 300) {
                return JsonMappers.DEFAULT.readTree(response.body());
            }
            String msg = "Entra ID 토큰 발급 실패 (HTTP " + sc + "): " + errorOf(response.body());
            // 토큰 endpoint 의 400 은 tenant·client·secret·scope 가 틀린 것이다 — 다시 보내도 같다.
            if (sc == 400) {
                throw new LlmAuthenticationException(msg, PROVIDER, sc, response.body());
            }
            throw LlmErrorTaxonomy.fromStatus(msg, PROVIDER, sc, response.body(),
                    response.headers().firstValue("Retry-After").orElse(null), null);
        } catch (LlmException e) {
            throw e;
        } catch (HttpTimeoutException e) {
            throw new LlmTimeoutException("Entra ID 토큰 발급 timed out", PROVIDER, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Entra ID 토큰 발급 interrupted", e);
        } catch (Exception e) {
            LlmException transport = LlmErrorTaxonomy.fromTransport("Entra ID 토큰 발급 실패", PROVIDER, e);
            throw transport != null ? transport : new IllegalStateException("Entra ID 토큰 발급 실패: " + e, e);
        }
    }

    // Entra 오류 응답의 error·error_description(AADSTS 코드)만 옮긴다 — 운영자가 원인을 찾는 단서는 거기 다 있다.
    private static String errorOf(String body) {
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(body);
            String error = node.path("error").asText("");
            String description = node.path("error_description").asText("");
            if (!error.isEmpty() || !description.isEmpty()) {
                return (error + " " + description.lines().findFirst().orElse("")).trim();
            }
        } catch (Exception ignored) {
            // JSON 이 아닌 응답(프록시 오류 화면 등) — 아래에서 앞부분만 싣는다
        }
        return body == null ? "" : body.substring(0, Math.min(body.length(), 200));
    }

    private static String form(Map<String, String> fields) {
        return fields.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
