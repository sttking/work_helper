package com.daquv.quvi.service.eval;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalCaseToolLimit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `EvalOptions` precedence 의 axis evaluation:
 *          (1) **per-test 우선 / global fallback** (`buildTimeThresholds` / `buildTrajectoryThresholds`
 *              가 EvalCase 의 명시값 우선, null 만 global default 로),
 *          (2) **threshold == null → axis 검증 skip (PASS)** — silent skip 으로 false-fail
 *              회피 (운영자가 명시 안 한 axis 는 평가 대상 아님),
 *          (3) **측정값 null → 위반으로 보지 않음** — broken measurement (예: nl2sql 실패로
 *              time 측정 못 한 케이스) 가 false fail 로 잡히지 않게,
 *          (4) **위반 시 reason 누적** — 모든 위반 사항을 한 줄로 (운영자가 한 번에 모든 fail
 *              원인 파악),
 *          (5) **perToolMax 에 없는 tool 무시** — 모르는 tool 은 한도 없음으로 처리 (whitelist
 *              방식. blacklist 였으면 새 tool 추가 시 silent fail),
 *          (6) **호출 안 한 tool 도 한도 0/N 통과** — actual=0 이면 limit 무관 통과 (사용 안 한
 *              tool 까지 강제 안 함).
 *          본 invariant 가 깨지면 (예: null threshold 가 strict-zero 로 해석) 운영자 silent path
 *          에서 의도와 다른 false-fail.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: CTX-A11, TI-I52
 */
class AxisEvaluatorTest {

    @Test
    @DisplayName("Time axis: thresholds == null → 통과")
    void timeAxisSkipsWhenThresholdsAreNull() {
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTime(1000L, 500L, null);
        assertThat(res.isPassed()).isTrue();
        assertThat(res.getFailReason()).isNull();
    }

    @Test
    @DisplayName("Time axis: 개별 threshold가 null인 항목은 스킵")
    void timeAxisIndividualNullSkips() {
        AxisEvaluator.TimeThresholds t = AxisEvaluator.TimeThresholds.builder()
                .maxNl2sqlTimeMs(null)
                .maxSqlExecTimeMs(2000L)
                .build();
        // nl2sql은 null이라 검증 안 함, sql_exec=1500 < 2000 → pass
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTime(99999L, 1500L, t);
        assertThat(res.isPassed()).isTrue();
    }

    @Test
    @DisplayName("Time axis: nl2sql/sql_exec 둘 다 위반 시 reason 누적")
    void timeAxisBothViolationsAccumulateReasons() {
        AxisEvaluator.TimeThresholds t = AxisEvaluator.TimeThresholds.builder()
                .maxNl2sqlTimeMs(500L)
                .maxSqlExecTimeMs(200L)
                .build();
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTime(1000L, 800L, t);
        assertThat(res.isPassed()).isFalse();
        assertThat(res.getFailReason()).contains("nl2sql_time=1000ms > max 500ms");
        assertThat(res.getFailReason()).contains("sql_exec_time=800ms > max 200ms");
    }

    @Test
    @DisplayName("Time axis: 임계값 측정값이 null인 경우 위반으로 보지 않음")
    void timeAxisNullMeasurementSkips() {
        AxisEvaluator.TimeThresholds t = AxisEvaluator.TimeThresholds.builder()
                .maxNl2sqlTimeMs(500L)
                .maxSqlExecTimeMs(200L)
                .build();
        // 측정값이 null이면 통과(검증할 수 없음). 잘못된 measurement으로 false fail을 내지 않도록.
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTime(null, null, t);
        assertThat(res.isPassed()).isTrue();
    }

    @Test
    @DisplayName("Trajectory axis: 전체 호출 총합 한도 위반")
    void trajectoryAxisTotalToolCallsExceeded() {
        AxisEvaluator.TrajectoryThresholds p = AxisEvaluator.TrajectoryThresholds.builder()
                .maxTotalToolCalls(5)
                .perToolMax(Map.of())
                .build();
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTrajectory(10, Map.of("ExecuteSql", 10), /*steps=*/null, p, /*expectation=*/null);
        assertThat(res.isPassed()).isFalse();
        assertThat(res.getFailReason()).contains("total_tool_calls=10 > max 5");
    }

    @Test
    @DisplayName("Trajectory axis: per-tool 한도 위반 + 미설정 tool 무시")
    void trajectoryAxisPerToolLimitsRespected() {
        AxisEvaluator.TrajectoryThresholds p = AxisEvaluator.TrajectoryThresholds.builder()
                .maxTotalToolCalls(null)
                .perToolMax(Map.of("ExecuteSql", 1, "GetTableSchema", 5))
                .build();
        Map<String, Integer> actual = Map.of(
                "ExecuteSql", 3,
                "GetTableSchema", 2,
                "Untracked", 99); // perToolMax에 없으므로 무시
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTrajectory(104, actual, /*steps=*/null, p, /*expectation=*/null);
        assertThat(res.isPassed()).isFalse();
        assertThat(res.getFailReason()).contains("ExecuteSql=3 > max 1");
        assertThat(res.getFailReason()).doesNotContain("Untracked");
        assertThat(res.getFailReason()).doesNotContain("GetTableSchema");
    }

    @Test
    @DisplayName("Trajectory axis: 호출 안 한 tool도 한도 0/N으로 통과")
    void trajectoryAxisMissingToolPasses() {
        AxisEvaluator.TrajectoryThresholds p = AxisEvaluator.TrajectoryThresholds.builder()
                .perToolMax(Map.of("NeverCalled", 3))
                .build();
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTrajectory(0, Map.of(), /*steps=*/null, p, /*expectation=*/null);
        assertThat(res.isPassed()).isTrue();
    }

    @Test
    @DisplayName("Trajectory axis: 도구 한도는 도구 이름 표기에 의존하지 않는다")
    void trajectoryAxisPerToolLimitIsNotationIndependent() {
        // 핸들러 name match 가 case-insensitive 라 모델이 어떤 표기로 불러도 도구는 정상 실행된다.
        // 대조를 문자열 정확 일치로 하면 그 호출이 0회로 읽혀 한도가 조용히 통과한다.
        AxisEvaluator.TrajectoryThresholds p = AxisEvaluator.TrajectoryThresholds.builder()
                .perToolMax(Map.of("ExecuteSql", 1))
                .build();
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTrajectory(3, Map.of("executeSql", 3), /*steps=*/null, p, /*expectation=*/null);
        assertThat(res.isPassed()).isFalse();
        assertThat(res.getFailReason()).contains("ExecuteSql=3 > max 1");
    }

    @Test
    @DisplayName("Trajectory axis: 옛 이름으로 적힌 한도도 지금 이름으로 관측된 호출에 걸린다")
    void trajectoryAxisFoldsLegacyAliasIntoCanonicalLimit() {
        // 이름 규약이 옮겨간 도구(listTable → ListTables)는 옛 이름이 한도 선언에 문자열로 앉아 있다.
        // 관측·선언 어느 쪽 표기든 같은 도구로 접혀야 선언이 살아남는다.
        AxisEvaluator.TrajectoryThresholds p = AxisEvaluator.TrajectoryThresholds.builder()
                .perToolMax(Map.of("listTable", 2))
                .build();
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTrajectory(4, Map.of("ListTables", 4), /*steps=*/null, p, /*expectation=*/null);
        assertThat(res.isPassed()).isFalse();
        assertThat(res.getFailReason()).contains("listTable=4 > max 2");
    }

    @Test
    @DisplayName("Trajectory axis: 한 실행에서 표기가 섞이면 합산해 한도에 건다")
    void trajectoryAxisSumsMixedNotationsOfSameTool() {
        AxisEvaluator.TrajectoryThresholds p = AxisEvaluator.TrajectoryThresholds.builder()
                .perToolMax(Map.of("ExecuteSql", 3))
                .build();
        AxisEvaluator.AxisResult res = AxisEvaluator.evaluateTrajectory(
                4, Map.of("ExecuteSql", 2, "executesql", 2), /*steps=*/null, p, /*expectation=*/null);
        assertThat(res.isPassed()).isFalse();
        assertThat(res.getFailReason()).contains("ExecuteSql=4 > max 3");
    }

    @Test
    @DisplayName("buildTimeThresholds: per-test 값이 우선, null이면 global default")
    void buildTimeThresholdsFallback() {
        EvalCase t = EvalCase.builder()
                .maxNl2sqlTimeMs(1000L)
                .maxSqlExecTimeMs(null) // global로 fallback 예상
                .build();
        AxisEvaluator.TimeThresholds out = AxisEvaluator.buildTimeThresholds(t, 9999L, 500L);
        assertThat(out.getMaxNl2sqlTimeMs()).isEqualTo(1000L);
        assertThat(out.getMaxSqlExecTimeMs()).isEqualTo(500L);
    }

    @Test
    @DisplayName("buildTrajectoryThresholds: EvalCaseToolLimit 리스트가 perToolMax로 변환")
    void buildTrajectoryThresholdsFromToolLimits() {
        EvalCase t = EvalCase.builder()
                .maxTotalToolCalls(20)
                .toolLimits(List.of(
                        EvalCaseToolLimit.builder().evalCaseId(1).toolName("A").maxCount(2).build(),
                        EvalCaseToolLimit.builder().evalCaseId(1).toolName("B").maxCount(5).build()))
                .build();
        AxisEvaluator.TrajectoryThresholds p = AxisEvaluator.buildTrajectoryThresholds(t, 999);
        assertThat(p.getMaxTotalToolCalls()).isEqualTo(20);
        assertThat(p.getPerToolMax()).containsEntry("A", 2).containsEntry("B", 5);
    }
}
