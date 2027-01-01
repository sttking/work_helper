package com.daquv.quviagent.settings;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.runtime.loop.RepeatedCallLimit;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

/**
 * 배포 전체의 루프 조정값 — 화면에서 저장한 칸은 그 값이, 비운 칸은 제품 기본값이 선다. quvi 에서 운영자가 조절하던 칸(창 초과 복구 횟수·
 * 압축 임계·반복 상한·같은 호출 반복 상한·헛도는 경고·상한에서 마지막 답)을 옮겼고, 값이 무효일 때의 규칙도 같다.
 *
 * <p>읽기는 매 턴이다. 저장한 instance 는 바로, 다른 instance 는 {@link #CACHE_MILLIS} 안에 새 값을 쓴다 — 재기동은 없다.
 */
@Slf4j
@Service
public class LoopTuningService implements LoopTuning.Source {

    static final String TEXT_TYPE = "loopTuning";
    static final String TEXT_ID = "deployment";
    static final String TEXT_FIELD = "body";
    // 매 턴마다 DB 를 읽지 않으려고 잠깐 들고 있다 — LlmCallPolicyService 와 같은 길이다.
    static final long CACHE_MILLIS = 10_000;

    public static final int MAX_ITERATIONS_CEILING = 1_000;
    public static final int MAX_REPEATED_FAILURES_CEILING = 100;
    public static final int MAX_OVERFLOW_RECOVERIES_CEILING = 20;
    public static final int WARN_AFTER_CEILING = 1_000;
    public static final int MAX_TOOL_CALLS_CEILING = 10_000;
    public static final int MAX_SUBAGENTS_CEILING = 20;
    public static final int SUBAGENT_SECONDS_CEILING = 3_600;
    public static final int MAX_REPORT_TURNS_CEILING = 100;
    public static final int TOOL_TIMEOUT_SECONDS_CEILING = 86_400;

    /** 저장한 모양 — 비운 칸은 null 이고 읽을 때 기본값이 선다. */
    @Getter
    @Setter
    @NoArgsConstructor
    static class Stored {
        private Integer maxIterations;
        private Integer maxRepeatedFailures;
        private Integer maxOverflowRecoveries;
        private Double compactRatio;
        private Integer noProgressWarnAfter;
        private Integer sameToolWarnAfter;
        private Boolean finalOnLimit;
        private Integer maxToolCalls;
        private Integer maxSubagents;
        private Integer subagentSeconds;
        private Integer maxSubSessions;
        private Integer maxReportTurns;
        private Integer toolTimeoutSeconds;
        private Boolean compactAhead;
        private String updatedBy;
        private Instant updatedAt;
    }

    /** 화면이 그리는 지금 값 — {@code values} 의 null 칸은 비운 칸(제품 기본값이 선다)이다. */
    public record View(Request values, LoopTuning effective, String updatedBy, Instant updatedAt, boolean stored) {
    }

    /** 저장할 값 — 빈 칸은 제품 기본값이다. */
    public record Request(Integer maxIterations, Integer maxRepeatedFailures, Integer maxOverflowRecoveries,
                          Double compactRatio, Integer noProgressWarnAfter, Integer sameToolWarnAfter,
                          Boolean finalOnLimit, Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds,
                          Integer maxSubSessions, Integer maxReportTurns, Integer toolTimeoutSeconds,
                          Boolean compactAhead) {

        public Request(Integer maxIterations, Integer maxRepeatedFailures, Integer maxOverflowRecoveries,
                       Double compactRatio, Integer noProgressWarnAfter, Integer sameToolWarnAfter, Boolean finalOnLimit,
                       Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds) {
            this(maxIterations, maxRepeatedFailures, maxOverflowRecoveries, compactRatio, noProgressWarnAfter,
                    sameToolWarnAfter, finalOnLimit, maxToolCalls, maxSubagents, subagentSeconds, null, null, null,
                    null);
        }

        public Request(Integer maxIterations, Integer maxRepeatedFailures, Integer maxOverflowRecoveries,
                       Double compactRatio, Integer noProgressWarnAfter, Integer sameToolWarnAfter, Boolean finalOnLimit,
                       Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds,
                       Integer maxSubSessions, Integer maxReportTurns) {
            this(maxIterations, maxRepeatedFailures, maxOverflowRecoveries, compactRatio, noProgressWarnAfter,
                    sameToolWarnAfter, finalOnLimit, maxToolCalls, maxSubagents, subagentSeconds, maxSubSessions,
                    maxReportTurns, null, null);
        }

        public Request(Integer maxIterations, Integer maxRepeatedFailures, Integer maxOverflowRecoveries,
                       Double compactRatio, Integer noProgressWarnAfter, Integer sameToolWarnAfter, Boolean finalOnLimit,
                       Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds,
                       Integer maxSubSessions, Integer maxReportTurns, Integer toolTimeoutSeconds) {
            this(maxIterations, maxRepeatedFailures, maxOverflowRecoveries, compactRatio, noProgressWarnAfter,
                    sameToolWarnAfter, finalOnLimit, maxToolCalls, maxSubagents, subagentSeconds, maxSubSessions,
                    maxReportTurns, toolTimeoutSeconds, null);
        }
    }

    private record Cached(LoopTuning tuning, long at) {
    }

    private final LongTexts texts;
    private final TransactionTemplate tx;

    // 읽기는 읽기 전에 본 값 그대로일 때만 결과를 올린다 — LlmCallPolicyService 와 같은 까닭이다.
    private final AtomicReference<Cached> cached = new AtomicReference<>();

    LoopTuningService(LongTexts texts, PlatformTransactionManager transactionManager) {
        this.texts = texts;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public LoopTuning current() {
        Cached c = cached.get();
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < CACHE_MILLIS) {
            return c.tuning();
        }
        LoopTuning tuning;
        try {
            Stored s = stored();
            tuning = s == null ? LoopTuning.DEFAULT : effective(s);
        } catch (RuntimeException e) {
            // 조정값을 못 읽었다고 턴을 세우지 않는다 — 마지막에 읽은 값으로 돌고, 다음 주기에 다시 읽는다.
            tuning = c != null ? c.tuning() : LoopTuning.DEFAULT;
            log.warn("[LoopTuning] 저장된 루프 조정값을 읽지 못해 {} 값으로 돈다: {}",
                    c != null ? "마지막에 읽은" : "제품 기본", e.toString());
        }
        cached.compareAndSet(c, new Cached(tuning, now));
        return tuning;
    }

    public View view() {
        Stored s;
        try {
            s = stored();
        } catch (IllegalStateException e) {
            // 화면이 통째로 못 뜨면 고쳐 저장할 자리도 사라진다 — 제품 기본값으로 그리고, 저장이 칸을 고친다.
            s = null;
        }
        if (s == null) {
            return new View(new Request(null, null, null, null, null, null, null, null, null, null),
                    LoopTuning.DEFAULT, null, null,
                    false);
        }
        return new View(new Request(s.getMaxIterations(), s.getMaxRepeatedFailures(), s.getMaxOverflowRecoveries(),
                s.getCompactRatio(), s.getNoProgressWarnAfter(), s.getSameToolWarnAfter(), s.getFinalOnLimit(), s.getMaxToolCalls(), s.getMaxSubagents(),
                s.getSubagentSeconds(), s.getMaxSubSessions(), s.getMaxReportTurns(), s.getToolTimeoutSeconds(),
                s.getCompactAhead()),
                effective(s), s.getUpdatedBy(), s.getUpdatedAt(), true);
    }

    /**
     * System Admin 인가는 호출자가 가린다. 회차 상한은 0(상한 없음)이 제품 기본값이라 비운 칸과 같고, 같은 호출 반복 상한·도구 호출 상한·
     * 서브에이전트 시간은 0 이하를, 헛도는 경고는 2 미만을 비운 칸으로 본다. 서브에이전트 수는 0 이 쓰지 않는 값이고,
     * 도구 호출 시간은 0 이 제한 없음이라 비운 칸과 다르다.
     *
     * @throws SettingRejectedException 범위 밖의 값 — 메시지는 화면에 보여도 된다
     */
    public LoopTuning save(String userId, Request r) {
        if (r == null) {
            throw new SettingRejectedException("nothing to save");
        }
        String reason = invalid(r);
        if (reason != null) {
            throw new SettingRejectedException(reason);
        }
        Stored next = new Stored();
        next.setMaxIterations(nonNegative(r.maxIterations()));
        next.setMaxRepeatedFailures(positive(r.maxRepeatedFailures()));
        next.setMaxOverflowRecoveries(r.maxOverflowRecoveries());
        next.setCompactRatio(r.compactRatio());
        next.setNoProgressWarnAfter(warnAfter(r.noProgressWarnAfter()));
        next.setSameToolWarnAfter(warnAfter(r.sameToolWarnAfter()));
        next.setFinalOnLimit(r.finalOnLimit());
        next.setMaxToolCalls(positive(r.maxToolCalls()));
        next.setMaxSubagents(nonNegative(r.maxSubagents()));
        next.setSubagentSeconds(positive(r.subagentSeconds()));
        next.setMaxSubSessions(positive(r.maxSubSessions()));
        next.setMaxReportTurns(positive(r.maxReportTurns()));
        next.setToolTimeoutSeconds(nonNegative(r.toolTimeoutSeconds()));
        next.setCompactAhead(r.compactAhead());
        next.setUpdatedBy(userId);
        next.setUpdatedAt(Instant.now());
        String json;
        try {
            json = JsonMappers.DATE_AS_STRING.writeValueAsString(next);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not serialise the loop tuning", e);
        }
        tx.executeWithoutResult(status -> texts.write(TEXT_TYPE, TEXT_ID, TEXT_FIELD, json));
        LoopTuning tuning = effective(next);
        cached.set(new Cached(tuning, System.currentTimeMillis()));
        return tuning;
    }

    /** 저장한 값을 지워 제품 기본값으로 되돌린다. */
    public void clear() {
        tx.executeWithoutResult(status -> texts.delete(TEXT_TYPE, TEXT_ID));
        cached.set(new Cached(LoopTuning.DEFAULT, System.currentTimeMillis()));
    }

    private static String invalid(Request r) {
        if (r.maxIterations() != null && r.maxIterations() > MAX_ITERATIONS_CEILING) {
            return "the iteration limit must be at most " + MAX_ITERATIONS_CEILING + " (empty or 0 means unlimited)";
        }
        if (r.maxRepeatedFailures() != null && r.maxRepeatedFailures() > MAX_REPEATED_FAILURES_CEILING) {
            return "the repeated call limit must be at most " + MAX_REPEATED_FAILURES_CEILING
                    + " (empty or 0 uses the default)";
        }
        if (r.maxOverflowRecoveries() != null
                && (r.maxOverflowRecoveries() < 0 || r.maxOverflowRecoveries() > MAX_OVERFLOW_RECOVERIES_CEILING)) {
            return "the overflow recovery count must be between 0 and " + MAX_OVERFLOW_RECOVERIES_CEILING;
        }
        if (r.compactRatio() != null
                && (r.compactRatio().isNaN() || r.compactRatio() < 0 || r.compactRatio() > 1)) {
            return "the compaction ratio must be between 0 (never compact) and 1";
        }
        if (r.maxToolCalls() != null && r.maxToolCalls() > MAX_TOOL_CALLS_CEILING) {
            return "the tool call limit must be at most " + MAX_TOOL_CALLS_CEILING + " (empty or 0 uses the default)";
        }
        if (r.maxSubagents() != null && r.maxSubagents() > MAX_SUBAGENTS_CEILING) {
            return "the subagent count must be at most " + MAX_SUBAGENTS_CEILING + " (0 turns subagents off)";
        }
        if (r.subagentSeconds() != null && r.subagentSeconds() > SUBAGENT_SECONDS_CEILING) {
            return "the subagent time limit must be at most " + SUBAGENT_SECONDS_CEILING
                    + " seconds (empty or 0 uses the default)";
        }
        if (r.maxReportTurns() != null && r.maxReportTurns() > MAX_REPORT_TURNS_CEILING) {
            return "the agent's turns in a row on handed-over work must be at most " + MAX_REPORT_TURNS_CEILING
                    + " (empty or 0 uses the default)";
        }
        if (r.toolTimeoutSeconds() != null && r.toolTimeoutSeconds() > TOOL_TIMEOUT_SECONDS_CEILING) {
            return "the tool call time limit must be at most " + TOOL_TIMEOUT_SECONDS_CEILING
                    + " seconds (0 means unlimited; empty uses the default)";
        }
        for (Integer warn : new Integer[] {r.noProgressWarnAfter(), r.sameToolWarnAfter()}) {
            if (warn != null && warn > WARN_AFTER_CEILING) {
                return "a warning count must be at most " + WARN_AFTER_CEILING + " (empty or below 2 turns it off)";
            }
        }
        return null;
    }

    private static Integer nonNegative(Integer v) {
        return v == null || v < 0 ? null : v;
    }

    private static Integer positive(Integer v) {
        return v == null || v <= 0 ? null : v;
    }

    private static Integer warnAfter(Integer v) {
        return v == null || v < 2 ? null : v;
    }

    private static LoopTuning effective(Stored s) {
        LoopTuning d = LoopTuning.DEFAULT;
        return new LoopTuning(
                s.getMaxIterations() == null || s.getMaxIterations() < 0 ? d.maxIterations() : s.getMaxIterations(),
                s.getMaxRepeatedFailures() == null || s.getMaxRepeatedFailures() <= 0
                        ? RepeatedCallLimit.DEFAULT_CAP : s.getMaxRepeatedFailures(),
                s.getMaxOverflowRecoveries() == null || s.getMaxOverflowRecoveries() < 0
                        ? d.maxOverflowRecoveries() : s.getMaxOverflowRecoveries(),
                s.getCompactRatio() == null || s.getCompactRatio().isNaN() ? d.compactRatio() : s.getCompactRatio(),
                new LoopGuard(s.getNoProgressWarnAfter() == null ? d.guard().noProgressWarnAfter()
                        : s.getNoProgressWarnAfter(),
                        s.getSameToolWarnAfter() == null ? d.guard().sameToolWarnAfter() : s.getSameToolWarnAfter(),
                        s.getFinalOnLimit() == null ? d.guard().finalOnLimit() : s.getFinalOnLimit()),
                s.getMaxToolCalls(), s.getMaxSubagents(), s.getSubagentSeconds(), s.getMaxSubSessions(),
                s.getMaxReportTurns(), s.getToolTimeoutSeconds(), s.getCompactAhead());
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
            throw new IllegalStateException("the saved loop tuning cannot be read; save it again", e);
        }
    }
}
