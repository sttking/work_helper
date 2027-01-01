package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.tool.EvalResultShape.Outcome;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — the vsPrevious ReadEval view status carries: given this run's verdicts and the previous
 *          run's, it sorts the cases into regressed, improved, moved between non-passing verdicts and not comparable. It
 *          compares only the cases this run covered; a case with no verdict on one side is counted neither as a pass nor
 *          as a failure and is kept, not dropped, under not comparable. Differing conditions are named.
 *
 * Rule: TI-C22
 */
class EvalResultShapeVersusTest {

    @Test
    void sortsEachCaseIntoRegressedImprovedMovedOrNotComparable() {
        List<Outcome> now = List.of(
                new Outcome(1, EvalResultShape.FAILED, List.of()),
                new Outcome(2, EvalResultShape.PASSED, List.of()),
                new Outcome(3, EvalResultShape.UNDECIDABLE, List.of("SHAPE")),
                new Outcome(4, EvalResultShape.PASSED, List.of()),
                new Outcome(5, EvalResultShape.FAILED, List.of()),
                new Outcome(6, EvalResultShape.PASSED, List.of()),
                new Outcome(7, EvalResultShape.NOT_JUDGED, List.of()),
                new Outcome(8, EvalResultShape.NOT_JUDGED, List.of()),
                new Outcome(9, EvalResultShape.NOT_JUDGED, List.of()));
        Map<Integer, String> previous = Map.of(
                1, EvalResultShape.PASSED,
                2, EvalResultShape.FAILED,
                3, EvalResultShape.FAILED,
                4, EvalResultShape.PASSED,
                5, EvalResultShape.NOT_JUDGED,
                7, EvalResultShape.PASSED,
                8, EvalResultShape.FAILED,
                9, EvalResultShape.NOT_JUDGED);
        EvalRunConditionDto same = EvalRunConditionDto.builder().llmModelName("m")
                .compare(Map.of("tolerance", 0.01)).build();

        Map<String, Object> v = EvalResultShape.versus(41L, now, previous, same, same);

        assertThat(v.get("runId")).isEqualTo(41L);
        assertThat(v.get("sameConditions")).isEqualTo(true);
        assertThat(v.get("regressed")).isEqualTo(List.of(1));
        assertThat(v.get("improved")).isEqualTo(List.of(2));
        assertThat(v.get("moved")).isEqualTo(List.of(Map.of("displayNo", 3, "from", "failed", "to", "undecidable")));
        // 5·9 는 직전에 판정이 없었고 6 은 직전 run 에 없었다 — 견줄 수 없다
        assertThat(v.get("notInPrevious")).isEqualTo(List.of(5, 6, 9));
        // 7·8 은 직전엔 판정이 있었는데 이번에 안 남았다 — 통과했던 7 도 흔적 없이 빠지지 않는다
        assertThat(v.get("notJudgedNow")).isEqualTo(List.of(7, 8));
    }

    @Test
    void namesTheConditionsThatDiffer() {
        EvalRunConditionDto before = EvalRunConditionDto.builder().llmModelName("a")
                .compare(Map.of("tolerance", 0.01)).build();
        EvalRunConditionDto after = EvalRunConditionDto.builder().llmModelName("b")
                .compare(Map.of("tolerance", 0.1)).build();

        Map<String, Object> v = EvalResultShape.versus(41L, List.of(), Map.of(), after, before);

        assertThat(v.get("sameConditions")).isEqualTo(false);
        assertThat(v.get("conditionDiff")).isEqualTo(Map.of(
                "llmModelName", List.of("a", "b"), "tolerance", List.of("0.01", "0.1")));
    }
}
