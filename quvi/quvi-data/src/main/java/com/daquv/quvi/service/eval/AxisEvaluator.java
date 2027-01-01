package com.daquv.quvi.service.eval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.dto.eval.ToolCallStepRecord;
import com.daquv.quvi.dto.eval.TrajectoryExpectation;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalCaseToolLimit;
import com.daquv.quvi.service.sl.manifest.SemanticNames;

import lombok.Builder;
import lombok.Value;

/**
 * eval 평가 축 중 Time / Trajectory 축을 평가한다.
 * Result 축은 SqlResultEvaluator, 기대 종류 축은 EvalComparisonService 가 처리.
 *
 * <p>모든 threshold 는 nullable 이고 <b>null 이면 그 항목은 통과(skip)</b>다 — 임계를 안 걸면
 * 축이 실패하지 않는다.
 *
 * <p>Trajectory 축은 두 종류의 선언을 AND 로 본다: 호출 <i>횟수</i> 상한(케이스 레벨)과 기대 Trajectory·금지
 * 기대(턴 레벨). 후자의 판정은 {@link TrajectoryEvaluator} 가 소유하고 여기서는 합치기만 한다 —
 * 축의 진입점이 하나여야 "어떤 턴이 축을 타는가"가 한 곳에서 읽힌다.
 */
public final class AxisEvaluator {

    private AxisEvaluator() {}

    @Value
    @Builder
    public static class AxisResult {
        boolean passed;
        String failReason;

        public static AxisResult pass() {
            return AxisResult.builder().passed(true).build();
        }

        public static AxisResult fail(String reason) {
            return AxisResult.builder().passed(false).failReason(reason).build();
        }
    }

    @Value
    @Builder
    public static class TimeThresholds {
        Long maxNl2sqlTimeMs;
        Long maxSqlExecTimeMs;
    }

    /** spec 어휘의 <b>Trajectory 술어</b> 중 호출 횟수 항목 — 열 전체에 거는 조건이라 턴이 아니라 케이스가 소유한다. */
    @Value
    @Builder
    public static class TrajectoryThresholds {
        Integer maxTotalToolCalls;
        /** per-tool 한도. null이면 global per-tool 한도 없음(현재 spec). */
        Map<String, Integer> perToolMax;
    }

    public static AxisResult evaluateTime(Long nl2sqlTimeMs, Long sqlExecTimeMs,
                                          TimeThresholds thresholds) {
        if (thresholds == null) return AxisResult.pass();
        List<String> reasons = new ArrayList<>();
        if (thresholds.getMaxNl2sqlTimeMs() != null && nl2sqlTimeMs != null
                && nl2sqlTimeMs > thresholds.getMaxNl2sqlTimeMs()) {
            reasons.add("nl2sql_time=" + nl2sqlTimeMs + "ms > max " + thresholds.getMaxNl2sqlTimeMs() + "ms");
        }
        if (thresholds.getMaxSqlExecTimeMs() != null && sqlExecTimeMs != null
                && sqlExecTimeMs > thresholds.getMaxSqlExecTimeMs()) {
            reasons.add("sql_exec_time=" + sqlExecTimeMs + "ms > max " + thresholds.getMaxSqlExecTimeMs() + "ms");
        }
        return reasons.isEmpty() ? AxisResult.pass() : AxisResult.fail(String.join("; ", reasons));
    }

    /**
     * @param steps       이 턴의 호출 열(거부된 시도 포함). 선언이 없으면 쓰이지 않는다.
     * @param expectation 턴 레벨 기대 Trajectory·Prohibited Call. null/빈 선언이면 한도만 본다.
     */
    public static AxisResult evaluateTrajectory(Integer totalToolCalls,
                                                Map<String, Integer> toolCallCounts,
                                                List<ToolCallStepRecord> steps,
                                                TrajectoryThresholds thresholds,
                                                TrajectoryExpectation expectation) {
        return evaluateTrajectory(totalToolCalls, toolCallCounts, steps, thresholds, expectation,
                SemanticNames.Readings.NONE);
    }

    /** @param names 인자 술어를 비교하기 전에 접을 이름 — {@link TrajectoryEvaluator#evaluate(TrajectoryExpectation, List, SemanticNames.Readings)} */
    public static AxisResult evaluateTrajectory(Integer totalToolCalls,
                                                Map<String, Integer> toolCallCounts,
                                                List<ToolCallStepRecord> steps,
                                                TrajectoryThresholds thresholds,
                                                TrajectoryExpectation expectation,
                                                SemanticNames.Readings names) {
        List<String> reasons = new ArrayList<>();
        TrajectoryEvaluator.Result declared = TrajectoryEvaluator.evaluate(expectation, steps, names);
        if (!declared.isPassed()) reasons.add(declared.getFailReason());

        if (thresholds == null) {
            return reasons.isEmpty() ? AxisResult.pass() : AxisResult.fail(String.join("; ", reasons));
        }

        if (thresholds.getMaxTotalToolCalls() != null
                && totalToolCalls != null
                && totalToolCalls > thresholds.getMaxTotalToolCalls()) {
            reasons.add("total_tool_calls=" + totalToolCalls + " > max " + thresholds.getMaxTotalToolCalls());
        }

        Map<String, Integer> perToolMax = thresholds.getPerToolMax();
        if (perToolMax != null && !perToolMax.isEmpty()) {
            Map<String, Integer> observed = canonicalCounts(toolCallCounts);
            // 결정적 순서를 위해 정렬
            for (Map.Entry<String, Integer> e : new TreeMap<>(perToolMax).entrySet()) {
                String tool = e.getKey();
                Integer max = e.getValue();
                if (max == null) continue;
                int actual = observed.getOrDefault(ToolName.canonicalKey(tool), 0);
                if (actual > max) {
                    reasons.add(tool + "=" + actual + " > max " + max);
                }
            }
        }
        return reasons.isEmpty() ? AxisResult.pass() : AxisResult.fail(String.join("; ", reasons));
    }

    /**
     * 관측된 호출 횟수를 canonical key 로 접는다 — 관측 키는 <b>모델이 쓴 원문 표기</b>이고 선언 키는
     * 운영자가 적은 표기라 둘이 갈릴 수 있는데, 호출 자체는 표기를 가리지 않고 실행된다. 접지 않으면
     * 실행된 도구의 한도가 0회로 읽혀 조용히 통과한다.
     *
     * <p>같은 canonical 로 접히는 관측 키가 여럿이면 <b>합산</b>한다 — 한 실행 안에서 표기가 섞여도
     * 한도는 그 도구 전체에 걸린다.
     */
    private static Map<String, Integer> canonicalCounts(Map<String, Integer> counts) {
        if (counts == null || counts.isEmpty()) return Map.of();
        Map<String, Integer> folded = new HashMap<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            folded.merge(ToolName.canonicalKey(e.getKey()), e.getValue(), Integer::sum);
        }
        return folded;
    }

    /**
     * per-test 값이 우선이고, null 인 항목만 global default 로 채운다.
     */
    public static TimeThresholds buildTimeThresholds(EvalCase test,
                                                     Long globalMaxNl2sqlTimeMs,
                                                     Long globalMaxSqlExecTimeMs) {
        return TimeThresholds.builder()
                .maxNl2sqlTimeMs(test.getMaxNl2sqlTimeMs() != null
                        ? test.getMaxNl2sqlTimeMs() : globalMaxNl2sqlTimeMs)
                .maxSqlExecTimeMs(test.getMaxSqlExecTimeMs() != null
                        ? test.getMaxSqlExecTimeMs() : globalMaxSqlExecTimeMs)
                .build();
    }

    /**
     * 총 호출 한도만 per-test → global 로 폴백한다. <b>per-tool 한도는 폴백이 없다</b> —
     * 항상 per-test({@link EvalCaseToolLimit})이고 global per-tool 한도는 spec 밖이다.
     */
    public static TrajectoryThresholds buildTrajectoryThresholds(EvalCase test,
                                                                 Integer globalMaxTotalToolCalls) {
        Map<String, Integer> perTool = new TreeMap<>();
        if (test.getToolLimits() != null) {
            for (EvalCaseToolLimit limit : test.getToolLimits()) {
                if (limit.getToolName() != null && limit.getMaxCount() != null) {
                    perTool.put(limit.getToolName(), limit.getMaxCount());
                }
            }
        }
        return TrajectoryThresholds.builder()
                .maxTotalToolCalls(test.getMaxTotalToolCalls() != null
                        ? test.getMaxTotalToolCalls() : globalMaxTotalToolCalls)
                .perToolMax(perTool)
                .build();
    }
}
