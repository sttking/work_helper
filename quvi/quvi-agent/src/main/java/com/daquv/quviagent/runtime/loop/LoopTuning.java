package com.daquv.quviagent.runtime.loop;

import java.time.Duration;

/**
 * 운영자가 배포 단위로 조절하는 루프의 값 — quvi 에서 운영자가 조절하던 칸(창 초과 복구 횟수·압축 임계·반복 상한·같은 호출 반복 상한·
 * 헛도는 경고·상한에서 마지막 답)과 같은 뜻, 같은 기본값이다. 회차 상한의 기본값만 quvi 와 다르다 — 0 이라 상한이 없다.
 *
 * @param maxIterations         한 턴의 회차 상한. 닿으면 도구 없는 답을 한 번 받는다
 * @param maxRepeatedFailures   같은 호출 반복 상한 — {@link RepeatedCallLimit}
 * @param maxOverflowRecoveries 한 턴에 창 초과를 접어 다시 받는 횟수. 0 이면 복구하지 않는다
 * @param compactRatio          압축 임계 — (모델 창 − 출력 상한) 중 입력이 이 비율에 닿으면 접는다. 0 이하면 압축하지 않는다
 * @param guard                 헛도는 루프의 경고와 상한에서의 마지막 답
 * @param maxToolCalls          한 턴의 도구 호출 상한. null 이면 배포 기본값({@link #DEFAULT_MAX_TOOL_CALLS})이 선다
 * @param maxSubagents          동시에 도는 서브에이전트 상한. 0 이면 서브에이전트를 쓰지 않는다. null 이면 배포 값이 선다
 * @param subagentSeconds       서브에이전트가 받는 시간 상한(초). null 이면 배포 기본값({@link #DEFAULT_SUBAGENT_SECONDS})이 선다
 * @param maxSubSessions        한 사람의 기본 채팅이 동시에 돌리는 서브 세션 상한. 0 이면 상한이 없다. null 이면 {@link #DEFAULT_MAX_SUB_SESSIONS}
 * @param maxReportTurns        기본 채팅에서 사람의 말 없이 이어지는 턴의 상한. null 이면 {@link #DEFAULT_MAX_REPORT_TURNS}
 * @param toolTimeoutSeconds    도구 호출 하나의 제한 시간(초). 0 이면 제한 없음. null 이면 배포 기본값({@link #DEFAULT_TOOL_TIMEOUT_SECONDS})이 선다
 * @param compactAhead          압축 임계 전에 뒤에서 미리 요약한다. null 이면 {@link #DEFAULT_COMPACT_AHEAD}
 */
public record LoopTuning(int maxIterations, int maxRepeatedFailures, int maxOverflowRecoveries, double compactRatio,
                         LoopGuard guard, Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds,
                         Integer maxSubSessions, Integer maxReportTurns, Integer toolTimeoutSeconds,
                         Boolean compactAhead) {

    /** 0 이면 회차 상한이 없다. */
    public static final int DEFAULT_MAX_ITERATIONS = 0;

    public static final int DEFAULT_MAX_TOOL_CALLS = 200;

    public static final int DEFAULT_MAX_SUBAGENTS = 3;

    public static final int DEFAULT_SUBAGENT_SECONDS = 600;

    public static final int DEFAULT_TOOL_TIMEOUT_SECONDS = (int) ToolSupervisor.Limits.DEFAULT.timeout().toSeconds();

    public static final int DEFAULT_MAX_SUB_SESSIONS = 0;

    public static final int DEFAULT_MAX_REPORT_TURNS = 10;

    /** quvi 의 운영 기본값({@code QUVI_BOT_MAX_OVERFLOW_RECOVERY}). */
    public static final int DEFAULT_MAX_OVERFLOW_RECOVERIES = 5;

    public static final double DEFAULT_COMPACT_RATIO = 0.8;

    public static final boolean DEFAULT_COMPACT_AHEAD = true;

    public static final LoopTuning DEFAULT = new LoopTuning(DEFAULT_MAX_ITERATIONS, RepeatedCallLimit.DEFAULT_CAP,
            DEFAULT_MAX_OVERFLOW_RECOVERIES, DEFAULT_COMPACT_RATIO, LoopGuard.DEFAULT, null, null, null);

    public LoopTuning {
        guard = guard == null ? LoopGuard.DEFAULT : guard;
    }

    public LoopTuning(int maxIterations, int maxRepeatedFailures, int maxOverflowRecoveries, double compactRatio,
                      LoopGuard guard, Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds) {
        this(maxIterations, maxRepeatedFailures, maxOverflowRecoveries, compactRatio, guard, maxToolCalls, maxSubagents,
                subagentSeconds, null, null, null, null);
    }

    public LoopTuning(int maxIterations, int maxRepeatedFailures, int maxOverflowRecoveries, double compactRatio,
                      LoopGuard guard, Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds,
                      Integer maxSubSessions, Integer maxReportTurns) {
        this(maxIterations, maxRepeatedFailures, maxOverflowRecoveries, compactRatio, guard, maxToolCalls, maxSubagents,
                subagentSeconds, maxSubSessions, maxReportTurns, null, null);
    }

    public LoopTuning(int maxIterations, int maxRepeatedFailures, int maxOverflowRecoveries, double compactRatio,
                      LoopGuard guard, Integer maxToolCalls, Integer maxSubagents, Integer subagentSeconds,
                      Integer maxSubSessions, Integer maxReportTurns, Integer toolTimeoutSeconds) {
        this(maxIterations, maxRepeatedFailures, maxOverflowRecoveries, compactRatio, guard, maxToolCalls, maxSubagents,
                subagentSeconds, maxSubSessions, maxReportTurns, toolTimeoutSeconds, null);
    }

    public boolean foldsAhead() {
        return compactAhead == null ? DEFAULT_COMPACT_AHEAD : compactAhead;
    }

    /** 0 이면 제한이 없다. */
    public Duration toolTimeout() {
        return Duration.ofSeconds(toolTimeoutSeconds == null ? DEFAULT_TOOL_TIMEOUT_SECONDS : toolTimeoutSeconds);
    }

    /** 0 이면 상한이 없다. */
    public int subSessionsAtOnce() {
        return maxSubSessions == null ? DEFAULT_MAX_SUB_SESSIONS : maxSubSessions;
    }

    public int reportTurnsInARow() {
        return maxReportTurns == null ? DEFAULT_MAX_REPORT_TURNS : maxReportTurns;
    }

    /** 턴마다 지금 값을 읽는 곳 — 운영자가 화면에서 고친 값이 재기동 없이 다음 턴부터 선다. */
    @FunctionalInterface
    public interface Source {

        LoopTuning current();
    }
}
