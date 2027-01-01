package com.daquv.quvi.service.eval;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Eval Case 행의 채점·한도 스칼라 열은 {@code EvalCaseVersionService} 의 한 목록이 정한다. fork(복사)·파일 가져오기·내보내기가 그
 * 목록을 따르므로, {@code EvalCase} 에 열이 늘면 이 목록(또는 아래의 구조 열)에 오르지 않을 때 시험이 깨진다 — 빠뜨린 열은 fork·가져오기에서 조용히 기본값으로
 * 돌아가기 때문이다.
 */
class EvalCaseScalarColumnsAreOneListTest {

    // 행의 정체·소속·번호·승격 근거·한도 목록 — 스칼라 열이 아니라 구조다.
    private static final Set<String> STRUCTURAL = Set.of("id", "universeId", "versionId", "caseKey", "displayNo",
            "promotionBasis", "toolLimits");

    @Test
    void everyColumnOfTheRowIsEitherStructureOrInTheScalarList() {
        List<String> scalarNames = EvalCaseVersionService.scalarValues(EvalCase.builder().build()).keySet().stream().toList();

        List<String> uncovered = Arrays.stream(EvalCase.class.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers()))
                .map(Field::getName)
                .filter(n -> !STRUCTURAL.contains(n) && !scalarNames.contains(n))
                .toList();

        assertThat(uncovered).as("EvalCase 에 열이 늘었는데 스칼라 목록에 없다 — fork·가져오기·내보내기에서 그 열이 빠진다").isEmpty();
    }

    @Test
    void copyingScalarsCarriesEveryColumnAndComparingSeesAnyDifference() {
        EvalCase from = EvalCase.builder().build();
        from.setIgnoreRowOrder(false);
        from.setIgnoreColumnOrder(false);
        from.setAllowExtraColumn(false);
        from.setAllowWiderRange(true);
        from.setCodeLabelEquivalent(true);
        from.setTolerance(0.5);
        from.setConditionCols("1,2");
        from.setMaxNl2sqlTimeMs(11L);
        from.setMaxSqlExecTimeMs(22L);
        from.setMaxTotalToolCalls(33);
        from.setPassLevel("low");
        from.setEvalProfile("teacher_a");
        from.setEvalSplit(EvalSplit.HELD_OUT);
        from.setStarterDraw(Boolean.FALSE);
        from.setTurn0OutcomeType("ASKS_CLARIFICATION");
        from.setTurn0GoldSourceId(41L);
        EvalCase to = EvalCase.builder().build();

        assertThat(EvalCaseVersionService.scalarsDiffer(from, to)).isTrue();
        EvalCaseVersionService.copyScalars(from, to);

        assertThat(EvalCaseVersionService.scalarsDiffer(from, to)).isFalse();
        assertThat(EvalCaseVersionService.scalarValues(to)).isEqualTo(EvalCaseVersionService.scalarValues(from))
                .containsEntry("maxTotalToolCalls", 33).containsEntry("tolerance", 0.5).containsEntry("passLevel", "low")
                .containsEntry("evalProfile", "teacher_a").containsEntry("starterDraw", Boolean.FALSE);
    }
}
