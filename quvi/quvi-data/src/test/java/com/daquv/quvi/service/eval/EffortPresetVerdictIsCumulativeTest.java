package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.eval.EffortPresetVerdictService.LevelCount;
import com.daquv.quvi.service.eval.EffortPresetVerdictService.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 단계로 돈 run 은 Pass 단계가 그 단계 이하인 Eval Case 를 모두 판정한다(누적). 그 위 단계의 케이스는
 * 판정에 들지 않고, 판정에 드는 케이스가 하나라도 Fail 이면 Fail, 실패 없이 Grain·Range·Undecidable 이 남으면 확인 필요다.
 *
 * Rule: TI-I94
 */
class EffortPresetVerdictIsCumulativeTest {

    private static LevelCount passed(int n) {
        return new LevelCount(n, n, List.of(), List.of());
    }

    @Test
    void aRun_judgesItsLevelAndEveryLevelBelow() {
        assertThat(EffortPresetVerdictService.judgedUpTo("none")).containsExactly("none");
        assertThat(EffortPresetVerdictService.judgedUpTo("medium")).containsExactly("none", "low", "medium");
        assertThat(EffortPresetVerdictService.judgedUpTo("high")).containsExactly("none", "low", "medium", "high");
        assertThat(EffortPresetVerdictService.judgedUpTo("max")).isEmpty();
    }

    @Test
    void aFailAboveTheRunLevel_doesNotJudgeIt() {
        Map<String, LevelCount> byLevel = Map.of(
                "low", passed(3),
                "high", new LevelCount(2, 0, List.of(7, 8), List.of()));
        assertThat(EffortPresetVerdictService.verdictOf(byLevel, EffortPresetVerdictService.judgedUpTo("medium")))
                .isEqualTo(Verdict.PASS);
        assertThat(EffortPresetVerdictService.verdictOf(byLevel, EffortPresetVerdictService.judgedUpTo("high")))
                .isEqualTo(Verdict.FAIL);
    }

    @Test
    void aHigherRunFailingALowerCase_failsTheRun() {
        Map<String, LevelCount> byLevel = Map.of(
                "low", new LevelCount(3, 2, List.of(4), List.of()),
                "high", passed(2));
        assertThat(EffortPresetVerdictService.verdictOf(byLevel, EffortPresetVerdictService.judgedUpTo("high")))
                .isEqualTo(Verdict.FAIL);
    }

    @Test
    void reviewWithoutFailure_needsReview_andNoJudgedCaseIsNoCases() {
        Map<String, LevelCount> review = Map.of("low", new LevelCount(2, 1, List.of(), List.of(5)));
        assertThat(EffortPresetVerdictService.verdictOf(review, EffortPresetVerdictService.judgedUpTo("low")))
                .isEqualTo(Verdict.REVIEW);
        assertThat(EffortPresetVerdictService.verdictOf(Map.of("high", passed(1)),
                EffortPresetVerdictService.judgedUpTo("low"))).isEqualTo(Verdict.NO_CASES);
    }
}
