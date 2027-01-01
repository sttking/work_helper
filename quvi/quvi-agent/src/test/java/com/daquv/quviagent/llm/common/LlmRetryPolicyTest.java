package com.daquv.quviagent.llm.common;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 어떤 LLM 호출 실패를 몇 번 다시 하는가와 얼마나 기다리는가. 횟수는 실패의 키(408·425·429·5xx 의
 * status, 나머지 5xx 는 {@code 5xx}, 연결 오류 {@code connection}, 타임아웃 {@code timeout})로 정하고, 키를 줄 수 없는
 * 실패(401/403·그 밖의 4xx·취소·컨텍스트 초과)는 횟수와 무관하게 다시 하지 않는다. 제품 기본값은 타임아웃을 다시 하지 않는다.
 * 대기는 지수로 늘되 상한을 넘지 않고, provider 의 Retry-After 가 더 길면 그것을 따른다.
 *
 * Rule: LLM-I12
 */
class LlmRetryPolicyTest {

    private static LlmRetryPolicy everythingFive() {
        return new LlmRetryPolicy(Map.of("408", 5, "425", 5, "429", 5, "5xx", 5, "connection", 5, "timeout", 5),
                2_000, 60_000);
    }

    @Test
    @DisplayName("실패마다 키가 정해진다 — status, 나머지 5xx, 연결 오류, 타임아웃")
    void keysOfRetryableFailures() {
        assertThat(LlmRetryPolicy.keyOf(new LlmRateLimitException("m", "p", 429, "b", null))).isEqualTo("429");
        assertThat(LlmRetryPolicy.keyOf(new LlmHttpException("m", "p", 503, "b"))).isEqualTo("503");
        assertThat(LlmRetryPolicy.keyOf(new LlmHttpException("m", "p", 408, "b"))).isEqualTo("408");
        assertThat(LlmRetryPolicy.keyOf(new LlmHttpException("m", "p", 425, "b"))).isEqualTo("425");
        assertThat(LlmRetryPolicy.keyOf(new LlmConnectionException("m", "p", new IOException()))).isEqualTo("connection");
        assertThat(LlmRetryPolicy.keyOf(new CompletionException(new LlmTimeoutException("m", "p")))).isEqualTo("timeout");
    }

    @Test
    @DisplayName("401·403·그 밖의 4xx·취소·컨텍스트 초과·LLM 밖의 실패는 횟수를 아무리 줘도 다시 하지 않는다")
    void neverRetriesWhatWaitingCannotFix() {
        LlmRetryPolicy generous = everythingFive().overriddenBy(LlmRetryOverride.everyKey(10));
        List<Throwable> never = List.of(
                new LlmAuthenticationException("m", "p", 401, "b"),
                new LlmAuthenticationException("m", "p", 403, "b"),
                new LlmHttpException("m", "p", 400, "b"),
                new LlmHttpException("m", "p", 404, "b"),
                new LlmHttpException("m", "p", 422, "b"),
                new LlmCancelledException("m", "p"),
                new ContextOverflowException("overflow"),
                // 503 을 감싼 초과 — 안쪽 503 이 아니라 바깥의 초과가 판정한다
                new ContextOverflowException("overflow", "p", new LlmHttpException("m", "p", 503, "b")),
                new CompletionException(new IllegalArgumentException("bad")));
        for (Throwable t : never) {
            assertThat(LlmRetryPolicy.keyOf(t)).as(t.toString()).isNull();
            assertThat(generous.retriesFor(t)).as(t.toString()).isZero();
        }
        assertThat(generous.retriesFor(null)).isZero();
    }

    @Test
    @DisplayName("다시 할 수 있는 키만 키다 — 저장 입구가 이것으로 거절한다")
    void onlyRetryableKeysAreKeys() {
        for (String key : List.of("408", "425", "429", "500", "501", "599", "5xx", "connection", "timeout")) {
            assertThat(LlmRetryPolicy.isKey(key)).as(key).isTrue();
        }
        for (String key : List.of("401", "403", "400", "404", "499", "600", "4xx", "50", "5000", "", "TIMEOUT")) {
            assertThat(LlmRetryPolicy.isKey(key)).as(key).isFalse();
        }
        assertThat(LlmRetryPolicy.isKey(null)).isFalse();
    }

    @Test
    @DisplayName("제품 기본값 — 429 3번, 408 1번, 5xx·연결 오류 2번, 타임아웃은 다시 하지 않는다")
    void shippedDefaults() {
        LlmRetryPolicy d = LlmRetryPolicy.DEFAULT;
        assertThat(d.retriesFor(new LlmRateLimitException("m", "p", 429, "b", null))).isEqualTo(3);
        assertThat(d.retriesFor(new LlmHttpException("m", "p", 408, "b"))).isEqualTo(1);
        assertThat(d.retriesFor(new LlmHttpException("m", "p", 503, "b"))).isEqualTo(2);
        assertThat(d.retriesFor(new LlmConnectionException("m", "p", new IOException()))).isEqualTo(2);
        assertThat(d.retriesFor(new LlmHttpException("m", "p", 425, "b"))).isZero();
        // 연결·요청·읽기·SDK 어느 타임아웃이든 LlmErrorTaxonomy 가 같은 타입으로 모으고, 그 키의 기본은 0 이다
        for (Throwable timeout : List.of(
                LlmErrorTaxonomy.fromTransport("m", "p", new HttpConnectTimeoutException("connect timed out")),
                LlmErrorTaxonomy.fromTransport("m", "p", new HttpTimeoutException("request timed out")),
                LlmErrorTaxonomy.fromTransport("m", "p", new SocketTimeoutException("Read timed out")),
                LlmErrorTaxonomy.fromTransport("m", "p", new RuntimeException("sdk", new SocketTimeoutException("x"))))) {
            assertThat(d.retriesFor(timeout)).as(String.valueOf(timeout)).isZero();
        }
        assertThat(d.baseDelayMs()).isEqualTo(2_000);
        assertThat(d.maxDelayMs()).isEqualTo(60_000);
    }

    @Test
    @DisplayName("제 횟수가 없는 5xx 는 5xx 의 횟수를, 그것도 없으면 다시 하지 않는다")
    void unlistedServerErrorFollowsTheCatchAll() {
        LlmRetryPolicy policy = new LlmRetryPolicy(Map.of("503", 4, "5xx", 1), 0, 0);
        assertThat(policy.retriesFor(new LlmHttpException("m", "p", 503, "b"))).isEqualTo(4);
        assertThat(policy.retriesFor(new LlmHttpException("m", "p", 501, "b"))).isEqualTo(1);

        LlmRetryPolicy noCatchAll = new LlmRetryPolicy(Map.of("503", 4), 0, 0);
        assertThat(noCatchAll.retriesFor(new LlmHttpException("m", "p", 501, "b"))).isZero();
        assertThat(noCatchAll.retriesFor(new LlmRateLimitException("m", "p", 429, "b", null))).isZero();
    }

    @Test
    @DisplayName("대기는 지수로 늘고 상한을 넘지 않으며, 절반은 보장되고 나머지는 흩어진다")
    void backoffDoublesWithinCapAndJitter() {
        LlmRetryPolicy policy = everythingFive();
        LlmException failure = new LlmHttpException("m", "p", 503, "b");

        // random=0 → 보장분(절반), random→1 → 전부
        assertThat(policy.delayBeforeRetry(1, failure, () -> 0.0)).isEqualTo(Duration.ofMillis(1_000));
        assertThat(policy.delayBeforeRetry(1, failure, () -> 0.999999)).isBetween(Duration.ofMillis(1_990), Duration.ofMillis(2_000));
        assertThat(policy.delayBeforeRetry(2, failure, () -> 0.999999)).isBetween(Duration.ofMillis(3_990), Duration.ofMillis(4_000));
        assertThat(policy.delayBeforeRetry(3, failure, () -> 0.999999)).isBetween(Duration.ofMillis(7_990), Duration.ofMillis(8_000));

        for (int retry = 1; retry <= 200; retry++) {
            assertThat(policy.delayBeforeRetry(retry, failure, () -> 0.999999))
                    .as("retry %d", retry).isLessThanOrEqualTo(Duration.ofMillis(60_000));
        }
    }

    @Test
    @DisplayName("provider 의 Retry-After 가 backoff 보다 길면 그것을 따르고, 그래도 상한은 넘지 않는다")
    void honorsRetryAfterUpToTheCap() {
        LlmRetryPolicy policy = everythingFive();
        LlmException tenSeconds = new LlmRateLimitException("m", "p", 429, "b", 10L);
        LlmException tenMinutes = new LlmRateLimitException("m", "p", 429, "b", 600L);
        LlmException oneSecond = new LlmRateLimitException("m", "p", 429, "b", 1L);

        assertThat(policy.delayBeforeRetry(1, tenSeconds, () -> 0.0)).isEqualTo(Duration.ofMillis(10_000));
        assertThat(policy.delayBeforeRetry(1, tenSeconds, () -> 0.999999))
                .isBetween(Duration.ofMillis(10_000), Duration.ofMillis(11_000));
        assertThat(policy.delayBeforeRetry(1, tenMinutes, () -> 0.0)).isEqualTo(Duration.ofMillis(60_000));
        // backoff 가 더 길면 backoff 다 — Retry-After 는 하한이다
        assertThat(policy.delayBeforeRetry(3, oneSecond, () -> 0.999999))
                .isBetween(Duration.ofMillis(7_990), Duration.ofMillis(8_000));
        // 5xx 의 Retry-After 와 래퍼 안쪽의 Retry-After 도 읽는다
        assertThat(policy.delayBeforeRetry(1,
                new CompletionException(new LlmHttpException("m", "p", 503, "b", 10L, null)), () -> 0.0))
                .isEqualTo(Duration.ofMillis(10_000));
    }

    @Test
    @DisplayName("값이 어긋나도 정책은 성립한다 — 음수 간격은 0, 상한이 base 보다 작으면 base, 모르는 키·음수 횟수는 버린다")
    void toleratesNonsenseValues() {
        LlmRetryPolicy odd = new LlmRetryPolicy(Map.of("401", 3, "429", -1, "503", 2), -5, -1);
        assertThat(odd.baseDelayMs()).isZero();
        assertThat(odd.delayBeforeRetry(4, new LlmHttpException("m", "p", 503, "b"), () -> 0.5)).isEqualTo(Duration.ZERO);
        assertThat(odd.retries()).containsOnlyKeys("503");

        assertThat(new LlmRetryPolicy(Map.of(), 5_000, 1_000).maxDelayMs()).isEqualTo(5_000);
    }
}
