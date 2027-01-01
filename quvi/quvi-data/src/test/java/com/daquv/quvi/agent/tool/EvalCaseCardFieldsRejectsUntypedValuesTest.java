package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Purpose: incident — 2026-10-29 (#2551), 큐의 Eval Case 편집 Suggestion 인자에 문자열 칸 대신 숫자가 오면
 *          {@code invalid} 가 ClassCastException 을 던져 판정 카드와 [Apply] 가 고칠 수 있는 입력 오류 대신
 *          INTERNAL_ERROR 로 끝났다. 정수 tolerance -1 은 검사를 빠져나갔다.
 */
class EvalCaseCardFieldsRejectsUntypedValuesTest {

    @Test
    void nonTextInNestedItemsIsRejectedWithTheReason() {
        assertThat(EvalCaseCardFields.invalid(Map.of("altGoldSqls", List.of(Map.of("sql", 123)))))
                .isEqualTo("every altGoldSqls item needs sql");
        assertThat(EvalCaseCardFields.invalid(Map.of("followUpTurns", List.of(Map.of("question", 1)))))
                .isEqualTo("every followUpTurns item needs question");
        assertThat(EvalCaseCardFields.invalid(Map.of("followUpTurns",
                List.of(Map.of("question", "and last year?", "goldSql", false)))))
                .isEqualTo("a follow-up turn expecting PRODUCES_SQL needs goldSql");
        assertThat(EvalCaseCardFields.invalid(Map.of("toolLimits", List.of(Map.of("toolName", 7, "maxCount", 1)))))
                .isEqualTo("every toolLimits item needs toolName and a maxCount of 0 or more");
    }

    @Test
    void nonTextInTopLevelTextFieldsIsRejected() {
        assertThat(EvalCaseCardFields.invalid(Map.of("goldSql", 123))).isEqualTo("goldSql must be text");
        assertThat(EvalCaseCardFields.invalid(Map.of("question", List.of("a")))).isEqualTo("question must be text");
    }

    @Test
    void negativeToleranceOfAnyNumberTypeIsRejected() {
        assertThat(EvalCaseCardFields.invalid(Map.of("tolerance", -1))).isEqualTo("tolerance must be 0 or more");
        assertThat(EvalCaseCardFields.invalid(Map.of("tolerance", -0.5))).isEqualTo("tolerance must be 0 or more");
        assertThat(EvalCaseCardFields.invalid(Map.of("tolerance", 0))).isNull();
    }

    @Test
    void wellFormedValuesStillPass() {
        assertThat(EvalCaseCardFields.invalid(Map.of(
                "goldSql", "SELECT 1",
                "altGoldSqls", List.of(Map.of("sql", "SELECT 1 AS x")),
                "followUpTurns", List.of(Map.of("question", "and last year?", "goldSql", "SELECT 2")),
                "toolLimits", List.of(Map.of("toolName", "ExecuteSql", "maxCount", 2))))).isNull();
    }
}
