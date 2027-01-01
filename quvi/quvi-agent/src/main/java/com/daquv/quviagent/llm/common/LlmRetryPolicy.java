package com.daquv.quviagent.llm.common;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.DoubleSupplier;

/**
 * LLM 호출 실패의 재시도 정책 — 실패의 키(HTTP status·{@code 5xx}·{@code connection}·{@code timeout})마다 몇 번 다시 하는가와
 * 그 사이 대기 간격. 값 객체라 바꾸지 않고, 층(배포 → version → node)은 {@link #overriddenBy} 로 얹는다.
 *
 * <p>계약: 키를 줄 수 없는 실패는 횟수와 무관하게 다시 하지 않는다 — 인증 실패(401/403)·그 밖의 4xx·취소·컨텍스트 초과.
 * 앞의 둘은 기다려도 같은 결과이고, 취소는 재시도하면 무효가 되고, 컨텍스트 초과는 압축이 처방이라 상위 loop 가 맡는다.
 */
public final class LlmRetryPolicy {

    public static final String ANY_5XX = "5xx";
    public static final String CONNECTION = "connection";
    public static final String TIMEOUT = "timeout";

    public static final long DEFAULT_BASE_DELAY_MS = 2_000;
    public static final long DEFAULT_MAX_DELAY_MS = 60_000;

    public static final int MAX_RETRIES = 10;
    public static final long MAX_BASE_DELAY_MS = 60_000;
    public static final long MAX_MAX_DELAY_MS = 600_000;

    // 타임아웃이 0 인 것은 응답 시간 상한을 넘긴 호출을 다시 부르면 사용자의 최악 대기가 배가 되기 때문이다.
    private static final Map<String, Integer> DEFAULT_RETRIES = sorted(Map.of(
            "429", 3, "408", 1, "500", 2, "502", 2, "503", 2, "504", 2,
            ANY_5XX, 2, CONNECTION, 2, TIMEOUT, 0));

    public static final LlmRetryPolicy DEFAULT =
            new LlmRetryPolicy(DEFAULT_RETRIES, DEFAULT_BASE_DELAY_MS, DEFAULT_MAX_DELAY_MS, null);

    // Retry-After 로 모두가 같은 순간에 되돌아오지 않도록 얹는 여유 비율
    private static final double RETRY_AFTER_JITTER = 0.1;
    private static final int MAX_DOUBLINGS = 20;

    private final Map<String, Integer> retries;
    private final long baseDelayMs;
    private final long maxDelayMs;
    private final Integer everyKey;

    /** 모르는 키·음수 횟수는 버리고, 음수 간격은 0, {@code maxDelayMs < baseDelayMs} 면 base 로 끌어올린다. */
    public LlmRetryPolicy(Map<String, Integer> retries, long baseDelayMs, long maxDelayMs) {
        this(retries, baseDelayMs, maxDelayMs, null);
    }

    private LlmRetryPolicy(Map<String, Integer> retries, long baseDelayMs, long maxDelayMs, Integer everyKey) {
        Map<String, Integer> kept = new TreeMap<>();
        if (retries != null) {
            retries.forEach((key, count) -> {
                if (isKey(key) && count != null && count >= 0) kept.put(key, count);
            });
        }
        this.retries = Collections.unmodifiableMap(kept);
        this.baseDelayMs = Math.max(0, baseDelayMs);
        this.maxDelayMs = Math.max(this.baseDelayMs, maxDelayMs);
        this.everyKey = everyKey;
    }

    /** 다시 할 수 있는 실패의 키인가 — 408·425·429·500~599 의 status, {@code 5xx}·{@code connection}·{@code timeout}. */
    public static boolean isKey(String key) {
        if (key == null) return false;
        if (ANY_5XX.equals(key) || CONNECTION.equals(key) || TIMEOUT.equals(key)) return true;
        if (key.length() != 3 || !key.chars().allMatch(Character::isDigit)) return false;
        int status = Integer.parseInt(key);
        return isRetryableStatus(status);
    }

    private static boolean isRetryableStatus(int status) {
        return status == 408 || status == 425 || status == 429 || (status >= 500 && status <= 599);
    }

    /**
     * 실패의 키. cause chain 의 가장 바깥 {@link LlmException} 이 정한다 — 래퍼(async·node)는 건너뛴다.
     *
     * @return 다시 할 수 없는 실패면 {@code null}
     */
    public static String keyOf(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof LlmCancelledException
                    || t instanceof ContextOverflowException
                    || t instanceof LlmAuthenticationException) {
                return null;
            }
            if (t instanceof LlmHttpException http) {
                return isRetryableStatus(http.getStatusCode()) ? String.valueOf(http.getStatusCode()) : null;
            }
            if (t instanceof LlmConnectionException) {
                return CONNECTION;
            }
            if (t instanceof LlmTimeoutException) {
                return TIMEOUT;
            }
            if (t instanceof LlmException) {
                return null;
            }
        }
        return null;
    }

    /** 이 실패를 몇 번까지 다시 하는가. 정확한 status 가 없으면 5xx 는 {@code 5xx} 의 값, 그 밖은 0. */
    public int retriesFor(Throwable throwable) {
        String key = keyOf(throwable);
        if (key == null) return 0;
        int layered = layeredRetries(key);
        if (everyKey == null) return layered;
        // node 횟수는 timeout 을 낮추기만 한다 — 429 전용이던 시절의 node 값이 응답 시간 상한을 넘긴 호출을 되풀이하게 두지 않는다.
        return TIMEOUT.equals(key) ? Math.min(everyKey, layered) : everyKey;
    }

    private int layeredRetries(String key) {
        Integer exact = retries.get(key);
        if (exact != null) return exact;
        if (key.startsWith("5") && !ANY_5XX.equals(key)) return retries.getOrDefault(ANY_5XX, 0);
        return 0;
    }

    /** override 가 정한 키·간격만 이 정책의 값을 대신한다. {@code null} 이면 그대로. */
    public LlmRetryPolicy overriddenBy(LlmRetryOverride override) {
        if (override == null) return this;
        Map<String, Integer> merged = new LinkedHashMap<>(retries);
        merged.putAll(override.retries());
        return new LlmRetryPolicy(merged,
                override.baseDelayMs() != null ? override.baseDelayMs() : baseDelayMs,
                override.maxDelayMs() != null ? override.maxDelayMs() : maxDelayMs,
                override.everyKey() != null ? Integer.valueOf(Math.max(0, override.everyKey())) : everyKey);
    }

    public Map<String, Integer> retries() {
        return retries;
    }

    public long baseDelayMs() {
        return baseDelayMs;
    }

    public long maxDelayMs() {
        return maxDelayMs;
    }

    /**
     * @param retryNumber 몇 번째 재시도인가(1부터)
     * @param cause       직전 실패 — {@code Retry-After} 를 읽는다
     * @param random      [0,1) — 테스트가 고정할 수 있게 받는다
     */
    public Duration delayBeforeRetry(int retryNumber, Throwable cause, DoubleSupplier random) {
        long exponential = Math.min(maxDelayMs, baseDelayMs);
        for (int i = 1; i < retryNumber && i <= MAX_DOUBLINGS && exponential < maxDelayMs; i++) {
            exponential = Math.min(maxDelayMs, exponential * 2);
        }
        // 절반은 보장, 절반은 흩뿌린다 — 같은 순간에 실패한 호출들이 같은 순간에 돌아오지 않게
        long half = exponential / 2;
        long backoff = half + (long) (random.getAsDouble() * (exponential - half));

        Long retryAfterSeconds = retryAfterOf(cause);
        long delay = backoff;
        if (retryAfterSeconds != null) {
            long hinted = retryAfterSeconds * 1_000L;
            hinted += (long) (random.getAsDouble() * hinted * RETRY_AFTER_JITTER);
            delay = Math.max(backoff, hinted);
        }
        // provider 가 더 오래 기다리라 해도 상한을 넘기지 않는다 — 사용자가 이 시간만큼 답을 기다린다
        return Duration.ofMillis(Math.min(maxDelayMs, delay));
    }

    private static Long retryAfterOf(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof LlmHttpException http && http.getRetryAfterSeconds() != null) {
                return Math.min(http.getRetryAfterSeconds(), Long.MAX_VALUE / 2_000L);
            }
        }
        return null;
    }

    private static Map<String, Integer> sorted(Map<String, Integer> values) {
        return Collections.unmodifiableMap(new TreeMap<>(values));
    }

    @Override
    public String toString() {
        return "LlmRetryPolicy" + retries + " every=" + everyKey + " delay=" + baseDelayMs + ".." + maxDelayMs + "ms";
    }
}
