package com.daquv.quvi.dto.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: refactor-safety — Suggestion [Apply] 가 보내는 평평한 본문의 결과 비교 설정 칸이 모두 비교 설정 변경에 닿고, 비교
 * 설정 칸이 없는 본문은 비교 설정을 바꾸지 않는다.
 */
class EvalCasePatchCarriesComparisonTest {

    @Test
    void everyFlatComparisonFieldReachesTheComparisonPatch() {
        Map<String, Object> body = Map.of(
                "goldSql", "SELECT 2",
                "conditionCols", List.of(0, 2),
                "ignoreRowOrder", true,
                "ignoreColumnOrder", false,
                "allowExtraColumn", true,
                "allowWiderRange", false,
                "codeLabelEquivalent", true,
                "tolerance", 0.5);

        EvalCasePatch patch = JsonMappers.DEFAULT.convertValue(body, EvalCasePatch.class);

        assertThat(patch.getGoldSql()).isEqualTo("SELECT 2");
        assertThat(patch.getComparison()).isEqualTo(EvalComparisonPatch.builder()
                .conditionCols(List.of(0, 2))
                .ignoreRowOrder(true)
                .ignoreColumnOrder(false)
                .allowExtraColumn(true)
                .allowWiderRange(false)
                .codeLabelEquivalent(true)
                .tolerance(0.5)
                .build());
    }

    @Test
    void aSingleComparisonFieldIsNotAnEmptyChange() {
        EvalCasePatch patch = JsonMappers.DEFAULT.convertValue(Map.of("codeLabelEquivalent", false), EvalCasePatch.class);

        assertThat(patch.getComparison().isEmpty()).isFalse();
        assertThat(patch.getComparison().getCodeLabelEquivalent()).isFalse();
    }

    @Test
    void aBodyWithoutComparisonFieldsLeavesTheComparisonAlone() {
        EvalCasePatch patch = JsonMappers.DEFAULT.convertValue(Map.of("question", "다른 질문"), EvalCasePatch.class);

        assertThat(patch.getComparison() == null || patch.getComparison().isEmpty()).isTrue();
    }

    @Test
    void theWireStaysFlat() {
        EvalCasePatch patch = EvalCasePatch.builder()
                .question("q")
                .comparison(EvalComparisonPatch.builder().ignoreRowOrder(true).build())
                .build();

        JsonNode tree = JsonMappers.DEFAULT.valueToTree(patch);

        assertThat(tree.has("comparison")).isFalse();
        assertThat(tree.get("ignoreRowOrder").asBoolean()).isTrue();
    }
}
