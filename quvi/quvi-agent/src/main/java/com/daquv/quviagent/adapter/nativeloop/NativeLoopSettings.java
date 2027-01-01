package com.daquv.quviagent.adapter.nativeloop;

import java.time.Duration;

import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.runtime.loop.RepeatedCallLimit;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.tool.canvas.ControlCanvasTool;

/**
 * 자체 루프의 조정값.
 *
 * @param maxIterations  한 턴의 회차 상한. 0 이면 상한이 없다. 닿으면 도구 없는 답을 한 번 받는다
 * @param compactRatio   압축 임계 — (모델 창 − 출력 상한) 중 입력이 이 비율에 닿으면 접는다. 0 이하면 압축하지 않는다
 * @param maxToolCalls   한 턴의 도구 호출 상한 — 서브에이전트의 몫도 여기서 떼어 간다
 * @param maxSubagents   동시에 도는 서브에이전트 상한. 0 이면 {@code delegate} 를 내놓지 않는다
 * @param maxDepth       서브에이전트 깊이 상한. 0(끔) 또는 1(자식은 자식을 못 낳는다)만 된다
 * @param subagentSeconds 서브에이전트가 {@code budget} 없이 받는 시간 상한(초)
 * @param toolLimits     도구 호출 하나의 제한 시간과 생존 신호 간격
 * @param maxRepeatedFailures 같은 호출 반복 상한 — {@link RepeatedCallLimit}
 * @param loopGuard      헛도는 루프의 경고와 상한에서의 마지막 답
 * @param saveResultMaxRows {@code SaveResultToFile} 이 한 파일에 쓰는 행의 상한 — 파일은 메모리에서 만들어진다
 * @param canvasLookWaitMs    {@code LookAtCanvas} 가 화면의 답을 기다리는 시간 — 화면은 이 안에서 사본을 그리고 데이터·글꼴을 기다려 잰다
 * @param canvasControlWaitMs {@code ControlCanvas} 가 화면의 답을 기다리는 시간 — 보이는 화면에 하는 일이라 look 보다 짧다
 * @param canvasControlMaxSteps {@code ControlCanvas} 한 번이 받는 단계의 수, 1~{@value ControlCanvasTool#MOST_STEPS}
 * @param followUps      끝난 턴 뒤에 이어 물을 질문을 LLM 한 번으로 만든다
 * @param maxOverflowRecoveries 한 턴에 창 초과를 접어 다시 받는 횟수
 * @param compactAhead   압축 임계 전에 뒤에서 미리 요약한다
 * @param tuning         null 이 아니면 {@link #forTurn} 이 턴마다 이것의 지금 값으로 회차 상한·압축 임계·같은 호출 반복 상한·창 초과 복구 횟수·
 *                       헛도는 경고를 덮고, 도구 호출 상한·서브에이전트 수·시간은 운영자가 칸을 채웠을 때만 덮는다 — 운영자가 화면에서 고친다
 */
public record NativeLoopSettings(int maxIterations, double compactRatio, int maxToolCalls, int maxSubagents,
                                 int maxDepth, int subagentSeconds, ToolSupervisor.Limits toolLimits,
                                 int maxRepeatedFailures, LoopGuard loopGuard,
                                 int saveResultMaxRows, long canvasLookWaitMs, long canvasControlWaitMs,
                                 int canvasControlMaxSteps, boolean followUps, int maxOverflowRecoveries, boolean compactAhead,
                                 LoopTuning.Source tuning) {

    public static final int DEFAULT_SAVE_RESULT_MAX_ROWS = 50_000;
    public static final long DEFAULT_CANVAS_LOOK_WAIT_MS = 20_000;
    public static final long DEFAULT_CANVAS_CONTROL_WAIT_MS = 10_000;

    public static final int DEFAULT_MAX_ITERATIONS = LoopTuning.DEFAULT_MAX_ITERATIONS;

    public static final NativeLoopSettings DEFAULT = new NativeLoopSettings(DEFAULT_MAX_ITERATIONS,
            LoopTuning.DEFAULT_COMPACT_RATIO);

    public NativeLoopSettings(int maxIterations, double compactRatio) {
        this(maxIterations, compactRatio, ToolSupervisor.Limits.DEFAULT);
    }

    public NativeLoopSettings(int maxIterations, double compactRatio, ToolSupervisor.Limits toolLimits) {
        this(maxIterations, compactRatio, LoopTuning.DEFAULT_MAX_TOOL_CALLS, LoopTuning.DEFAULT_MAX_SUBAGENTS, 1,
                LoopTuning.DEFAULT_SUBAGENT_SECONDS, toolLimits);
    }

    public NativeLoopSettings(int maxIterations, double compactRatio, int maxToolCalls, int maxSubagents,
                              int maxDepth, int subagentSeconds) {
        this(maxIterations, compactRatio, maxToolCalls, maxSubagents, maxDepth, subagentSeconds,
                ToolSupervisor.Limits.DEFAULT);
    }

    public NativeLoopSettings(int maxIterations, double compactRatio, int maxToolCalls, int maxSubagents,
                              int maxDepth, int subagentSeconds, ToolSupervisor.Limits toolLimits) {
        this(maxIterations, compactRatio, maxToolCalls, maxSubagents, maxDepth, subagentSeconds, toolLimits,
                RepeatedCallLimit.DEFAULT_CAP, LoopGuard.DEFAULT, DEFAULT_SAVE_RESULT_MAX_ROWS,
                DEFAULT_CANVAS_LOOK_WAIT_MS, DEFAULT_CANVAS_CONTROL_WAIT_MS, ControlCanvasTool.DEFAULT_MAX_STEPS, false,
                LoopTuning.DEFAULT_MAX_OVERFLOW_RECOVERIES, LoopTuning.DEFAULT_COMPACT_AHEAD, null);
    }

    public NativeLoopSettings {
        if (maxIterations < 0) {
            throw new IllegalArgumentException("maxIterations 는 0 이상이다(0 = 무제한): " + maxIterations);
        }
        if (maxToolCalls <= 0 || subagentSeconds <= 0) {
            throw new IllegalArgumentException("maxToolCalls·subagentSeconds 는 양수다");
        }
        if (maxSubagents < 0) {
            throw new IllegalArgumentException("maxSubagents 는 0 이상이다: " + maxSubagents);
        }
        if (maxDepth < 0 || maxDepth > 1) {
            throw new IllegalArgumentException("maxDepth 는 0 또는 1 이다(깊이 2 이상은 지원하지 않는다): " + maxDepth);
        }
        if (saveResultMaxRows <= 0 || canvasLookWaitMs <= 0 || canvasControlWaitMs <= 0) {
            throw new IllegalArgumentException("saveResultMaxRows·canvasLookWaitMs·canvasControlWaitMs 는 양수다");
        }
        if (canvasControlMaxSteps < 1 || canvasControlMaxSteps > ControlCanvasTool.MOST_STEPS) {
            throw new IllegalArgumentException("canvasControlMaxSteps 는 1~" + ControlCanvasTool.MOST_STEPS + " 이다: "
                    + canvasControlMaxSteps);
        }
        toolLimits = toolLimits == null ? ToolSupervisor.Limits.DEFAULT : toolLimits;
        if (maxRepeatedFailures <= 0) {
            maxRepeatedFailures = RepeatedCallLimit.DEFAULT_CAP;
        }
        loopGuard = loopGuard == null ? LoopGuard.DEFAULT : loopGuard;
        if (maxOverflowRecoveries < 0) {
            throw new IllegalArgumentException("maxOverflowRecoveries 는 0 이상이다: " + maxOverflowRecoveries);
        }
    }

    /** 배포 설정이 정하는 도구·턴 끝의 값을 바꾼 사본. */
    public NativeLoopSettings withTurnOptions(int saveResultMaxRows, long canvasLookWaitMs, long canvasControlWaitMs,
                                              boolean followUps) {
        return new NativeLoopSettings(maxIterations, compactRatio, maxToolCalls, maxSubagents, maxDepth,
                subagentSeconds, toolLimits, maxRepeatedFailures, loopGuard, saveResultMaxRows, canvasLookWaitMs,
                canvasControlWaitMs, canvasControlMaxSteps, followUps, maxOverflowRecoveries, compactAhead, tuning);
    }

    public NativeLoopSettings withCanvasControlMaxSteps(int canvasControlMaxSteps) {
        return new NativeLoopSettings(maxIterations, compactRatio, maxToolCalls, maxSubagents, maxDepth,
                subagentSeconds, toolLimits, maxRepeatedFailures, loopGuard, saveResultMaxRows, canvasLookWaitMs,
                canvasControlWaitMs, canvasControlMaxSteps, followUps, maxOverflowRecoveries, compactAhead, tuning);
    }

    public NativeLoopSettings withSubagents(int maxSubagents, int maxDepth) {
        return new NativeLoopSettings(maxIterations, compactRatio, maxToolCalls, maxSubagents, maxDepth,
                subagentSeconds, toolLimits, maxRepeatedFailures, loopGuard, saveResultMaxRows, canvasLookWaitMs,
                canvasControlWaitMs, canvasControlMaxSteps, followUps, maxOverflowRecoveries, compactAhead, tuning);
    }

    /** 운영자가 고치는 루프의 값을 턴마다 읽는 곳을 단 사본 — 이 값으로 회차 상한 따위는 {@link #forTurn} 이 덮는다. */
    public NativeLoopSettings withTuning(LoopTuning.Source tuning) {
        return new NativeLoopSettings(maxIterations, compactRatio, maxToolCalls, maxSubagents, maxDepth,
                subagentSeconds, toolLimits, maxRepeatedFailures, loopGuard, saveResultMaxRows, canvasLookWaitMs,
                canvasControlWaitMs, canvasControlMaxSteps, followUps, maxOverflowRecoveries, compactAhead, tuning);
    }

    /** 이 턴이 쓸 값 — {@code tuning} 이 있으면 그것의 지금 값이 서고, 없으면 이 값 그대로다. 턴 하나는 읽은 한 벌로 끝까지 돈다. */
    public NativeLoopSettings forTurn() {
        if (tuning == null) {
            return this;
        }
        LoopTuning t = tuning.current();
        return new NativeLoopSettings(t.maxIterations(), t.compactRatio(),
                t.maxToolCalls() != null ? t.maxToolCalls() : maxToolCalls,
                t.maxSubagents() != null ? t.maxSubagents() : maxSubagents, maxDepth,
                t.subagentSeconds() != null ? t.subagentSeconds() : subagentSeconds,
                t.toolTimeoutSeconds() != null
                        ? new ToolSupervisor.Limits(Duration.ofSeconds(t.toolTimeoutSeconds()), toolLimits.progressInterval())
                        : toolLimits,
                t.maxRepeatedFailures(), t.guard(), saveResultMaxRows, canvasLookWaitMs,
                canvasControlWaitMs, canvasControlMaxSteps, followUps, t.maxOverflowRecoveries(), t.foldsAhead(), null);
    }

    /** 서브에이전트를 내놓는가. */
    public boolean subagentsEnabled() {
        return maxSubagents > 0 && maxDepth >= 1;
    }
}
