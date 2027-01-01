package com.daquv.quviagent.settings;

import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.daquv.quviagent.llm.common.LlmCallPolicy;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

/**
 * 배포 전체의 LLM 호출 정책 — 동시 호출 상한과 실패 키별 재시도. 화면에서 저장한 값이 있으면 그것이, 없으면 제품 기본값이 선다.
 * quvi-data 의 {@code LlmCallPolicyService} 를 옮겼다 — quring 에는 Semantic Layer version 이 없어 version 의 덮기는 없다.
 *
 * <p>읽기는 매 LLM 호출이다. 저장한 instance 는 바로, 다른 instance 는 {@link #CACHE_MILLIS} 안에 새 값을 쓴다 — 재기동은 없다.
 */
@Slf4j
@Service
public class LlmCallPolicyService implements LlmCallPolicy.Source {

    // 재시도 키는 상태 코드마다 하나라 다 채우면 배포 설정 한 줄(255자)을 넘는다 — 긴 글 표에 둔다.
    static final String TEXT_TYPE = "llmCallPolicy";
    static final String TEXT_ID = "deployment";
    static final String TEXT_FIELD = "body";
    // 매 LLM 호출마다 DB 를 읽지 않으려고 잠깐 들고 있다 — 여러 instance 배포에서 다른 instance 가 저장한 값은
    // 이만큼 늦게 먹는다. 길게 잡으면 화면에서 바꾼 정책이 "안 먹는다" 로 읽힌다.
    static final long CACHE_MILLIS = 10_000;

    public static final int MAX_CONCURRENT_CALLS = 1_000;

    private static final String KEY_RULE = "408, 425, 429, 500-599, 5xx, connection, timeout";

    @Getter
    @Setter
    @NoArgsConstructor
    static class Stored {
        private int maxConcurrentCalls;
        private long baseDelayMs;
        private long maxDelayMs;
        private Map<String, Integer> retries;
        private String updatedBy;
        private Instant updatedAt;
    }

    /** 화면이 그리는 지금 값 — {@code stored} 가 null 이면 제품 기본값이다. */
    public record View(LlmCallPolicy policy, String updatedBy, Instant updatedAt, boolean stored) {
    }

    /** 저장할 값 — 빈 칸은 제품 기본값이다. */
    public record Request(Integer maxConcurrentCalls, Long baseDelayMs, Long maxDelayMs, Map<String, Integer> retries) {
    }

    private record Cached(LlmCallPolicy policy, long at) {
    }

    private final LongTexts texts;
    private final TransactionTemplate tx;

    // 읽기는 읽기 전에 본 값 그대로일 때만 결과를 올린다 — 저장이 그 사이에 새 값을 올렸으면 읽기가 가져온 옛 값이 그것을
    // 덮지 않는다. 저장·지우기가 null 을 올리면 빈 캐시에서 시작한 읽기의 비교가 맞아떨어져 옛 값이 다시 선다 — 새 Cached 를 올린다.
    private final AtomicReference<Cached> cached = new AtomicReference<>();

    LlmCallPolicyService(LongTexts texts, PlatformTransactionManager transactionManager) {
        this.texts = texts;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public LlmCallPolicy current() {
        Cached c = cached.get();
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < CACHE_MILLIS) {
            return c.policy();
        }
        LlmCallPolicy policy;
        try {
            Stored s = stored();
            policy = s == null ? LlmCallPolicy.DEFAULT : policyOf(s);
        } catch (RuntimeException e) {
            // 정책을 못 읽었다고 LLM 호출을 세우지 않는다 — 마지막에 읽은 값으로 돌고, 다음 주기에 다시 읽는다.
            policy = c != null ? c.policy() : LlmCallPolicy.DEFAULT;
            log.warn("[LlmCallPolicy] 저장된 LLM 호출 정책을 읽지 못해 {} 값으로 돈다: {}",
                    c != null ? "마지막에 읽은" : "제품 기본", e.toString());
        }
        cached.compareAndSet(c, new Cached(policy, now));
        return policy;
    }

    public View view() {
        Stored s;
        try {
            s = stored();
        } catch (IllegalStateException e) {
            // 화면이 통째로 못 뜨면 고쳐 저장할 자리도 사라진다 — 제품 기본값으로 그리고, 저장이 칸을 고친다.
            s = null;
        }
        return s == null ? new View(LlmCallPolicy.DEFAULT, null, null, false)
                : new View(policyOf(s), s.getUpdatedBy(), s.getUpdatedAt(), true);
    }

    /**
     * System Admin 인가는 호출자가 가린다.
     *
     * @throws SettingRejectedException 범위 밖의 값이거나 재시도하지 않는 오류의 키 — 메시지는 화면에 보여도 된다
     */
    public LlmCallPolicy save(String userId, Request r) {
        if (r == null) {
            throw new SettingRejectedException("nothing to save");
        }
        Stored next = new Stored();
        next.setMaxConcurrentCalls(r.maxConcurrentCalls() == null
                ? LlmCallPolicy.DEFAULT.maxConcurrentCalls() : r.maxConcurrentCalls());
        next.setBaseDelayMs(r.baseDelayMs() == null ? LlmRetryPolicy.DEFAULT.baseDelayMs() : r.baseDelayMs());
        next.setMaxDelayMs(r.maxDelayMs() == null ? LlmRetryPolicy.DEFAULT.maxDelayMs() : r.maxDelayMs());
        next.setRetries(r.retries() == null ? LlmRetryPolicy.DEFAULT.retries() : new TreeMap<>(r.retries()));
        String reason = invalidCap(next.getMaxConcurrentCalls());
        if (reason == null) reason = invalidDelays(next.getBaseDelayMs(), next.getMaxDelayMs());
        if (reason == null) reason = invalidRetries(next.getRetries());
        if (reason != null) {
            throw new SettingRejectedException(reason);
        }
        next.setUpdatedBy(userId);
        next.setUpdatedAt(Instant.now());
        String json;
        try {
            json = JsonMappers.DATE_AS_STRING.writeValueAsString(next);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not serialise the LLM call policy", e);
        }
        tx.executeWithoutResult(status -> texts.write(TEXT_TYPE, TEXT_ID, TEXT_FIELD, json));
        LlmCallPolicy policy = policyOf(next);
        cached.set(new Cached(policy, System.currentTimeMillis()));
        return policy;
    }

    /** 저장한 값을 지워 제품 기본값으로 되돌린다. */
    public void clear() {
        tx.executeWithoutResult(status -> texts.delete(TEXT_TYPE, TEXT_ID));
        cached.set(new Cached(LlmCallPolicy.DEFAULT, System.currentTimeMillis()));
    }

    private static String invalidCap(int cap) {
        if (cap < 0 || cap > MAX_CONCURRENT_CALLS) {
            return "the concurrent call limit must be between 0 (no limit) and " + MAX_CONCURRENT_CALLS;
        }
        return null;
    }

    private static String invalidDelays(long base, long max) {
        if (base < 0 || base > LlmRetryPolicy.MAX_BASE_DELAY_MS) {
            return "the base retry delay must be between 0 and " + LlmRetryPolicy.MAX_BASE_DELAY_MS + " ms";
        }
        if (max < 0 || max > LlmRetryPolicy.MAX_MAX_DELAY_MS) {
            return "the maximum retry delay must be between 0 and " + LlmRetryPolicy.MAX_MAX_DELAY_MS + " ms";
        }
        if (max < base) {
            return "the maximum retry delay must not be shorter than the base delay";
        }
        return null;
    }

    private static String invalidRetries(Map<String, Integer> retries) {
        for (Map.Entry<String, Integer> e : retries.entrySet()) {
            if (!LlmRetryPolicy.isKey(e.getKey())) {
                return "'" + e.getKey() + "' is not an error that can be retried — the keys are " + KEY_RULE;
            }
            Integer count = e.getValue();
            if (count == null) {
                return "the retry count for " + e.getKey() + " is empty";
            }
            if (count < 0 || count > LlmRetryPolicy.MAX_RETRIES) {
                return "the retry count for " + e.getKey() + " must be between 0 and " + LlmRetryPolicy.MAX_RETRIES;
            }
        }
        return null;
    }

    private static LlmCallPolicy policyOf(Stored s) {
        return new LlmCallPolicy(s.getMaxConcurrentCalls(),
                new LlmRetryPolicy(s.getRetries(), s.getBaseDelayMs(), s.getMaxDelayMs()));
    }

    /** @return 저장한 적 없으면 null */
    private Stored stored() {
        String json = tx.execute(status -> texts.read(TEXT_TYPE, TEXT_ID, TEXT_FIELD));
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.STORED.readValue(json, Stored.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the saved LLM call policy cannot be read; save it again", e);
        }
    }
}
