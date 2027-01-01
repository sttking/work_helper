package com.daquv.quvi.service.answertemplate;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 못 채운 구멍은 첫 실패에서 멈추지 않고 전부, 구멍 번호·식·어긴 규칙·고치는 법과 함께 보고된다.
 * 고친 예는 실패한 구멍의 식이 가리킨 표와 컬럼으로 쓰이고, 셀 값은 담지 않는다.
 *
 * Rule: MSF-DC2
 */
class TemplateProblemsTest {

    private final AnswerTemplateRenderer renderer = new AnswerTemplateRenderer();

    private List<TemplateProblem> problemsOf(String template) {
        return renderer.fill(template, ResultFixture.sample()).problems();
    }

    @Test
    @DisplayName("틀린 구멍이 둘이면 둘 다 번호와 식을 달고 보고되고, 맞는 구멍은 보고되지 않는다")
    void everyFailingHoleIsReported() {
        AnswerTemplateRenderer.Filled filled = renderer.fill(
                "{Table1['cnt'].sum()}건, {Table1['nope'].sum()}원, {Table1[Table1['cnt'] > 1]['amt'].sum()}원",
                ResultFixture.sample());

        assertThat(filled.holes()).isEqualTo(3);
        assertThat(filled.rendered()).isNull();
        assertThat(filled.problems()).extracting(TemplateProblem::hole, TemplateProblem::rule)
                .containsExactly(tuple(2, TemplateRule.UNKNOWN_COLUMN),
                        tuple(3, TemplateRule.FRAME_OPERATION));
        assertThat(filled.problems().get(0).expression()).isEqualTo("Table1['nope'].sum()");
    }

    @Test
    @DisplayName("행을 거르는 식은 필터 금지로 분류되고, 예는 조건 컬럼이 아니라 값을 읽는 컬럼을 가리킨다")
    void rowFilterPointsAtTheValueColumn() {
        TemplateProblem problem = problemsOf("{Table1[Table1['cnt'] == 2]['amt'].iloc[0]}").get(0);

        assertThat(problem.rule()).isEqualTo(TemplateRule.FRAME_OPERATION);
        assertThat(problem.fix()).contains("one row per value").contains("(this table has 3)");
        assertThat(problem.example()).isEqualTo("{Table1['amt'].iloc[0]}");
    }

    @Test
    @DisplayName("표를 내는 메서드(query·groupby 등)도 같은 규칙으로 분류된다")
    void frameMethodsAreFrameOperations() {
        assertThat(problemsOf("{Table1.query('cnt > 1')['amt'].sum()}")).extracting(TemplateProblem::rule)
                .containsExactly(TemplateRule.FRAME_OPERATION);
        assertThat(problemsOf("{Table1.groupby('city')['amt'].sum()}")).extracting(TemplateProblem::rule)
                .containsExactly(TemplateRule.FRAME_OPERATION);
    }

    @Test
    @DisplayName("슬라이스는 ':' 규칙으로 분류되고 예는 값을 하나씩 꺼낸다")
    void sliceIsItsOwnRule() {
        TemplateProblem problem = problemsOf("{Table1['amt'].tolist()[0:2]}").get(0);

        assertThat(problem.rule()).isEqualTo(TemplateRule.SLICE_OR_LAMBDA);
        assertThat(problem.example()).isEqualTo("{Table1['amt'].tolist()[0]}, {Table1['amt'].tolist()[1]}");
    }

    @Test
    @DisplayName("없는 컬럼은 가장 비슷한 실제 컬럼을 짚어 준다")
    void unknownColumnNamesTheClosest() {
        TemplateProblem problem = problemsOf("{Table1['AMT_total'].sum()}").get(0);

        assertThat(problem.rule()).isEqualTo(TemplateRule.UNKNOWN_COLUMN);
        assertThat(problem.fix()).contains("'amt'");
        assertThat(problem.example()).isEqualTo("{Table1['amt'].sum()}");
    }

    @Test
    @DisplayName("고친 예에는 셀 값이 들어가지 않는다")
    void exampleCarriesNoCellValues() {
        // 식에 쓴 글자는 부른 쪽이 쓴 것이다 — 데이터에만 있는 값(2번째 행의 부산·20.25)이 지적에 새면 안 된다.
        for (TemplateProblem problem : problemsOf("{Table1[Table1['cnt'] == 2]['amt'].iloc[0]}")) {
            assertThat(problem.example() + problem.fix() + problem.message()).doesNotContain("부산", "20.25");
        }
    }

    @Test
    @DisplayName("구멍 밖의 문법 오류는 0번 지적으로 보고된다")
    void templateLevelSyntaxIsHoleZero() {
        TemplateProblem problem = problemsOf("합계 {Table1['amt'].sum()").get(0);

        assertThat(problem.hole()).isZero();
        assertThat(problem.expression()).isNull();
        assertThat(problem.rule()).isEqualTo(TemplateRule.SYNTAX);
    }

    @Test
    @DisplayName("0 나누기는 데이터 탓이라 고쳐 쓰는 대신 문장에서 빼라고 말한다")
    void divisionByZeroTellsToLeaveItOut() {
        TemplateProblem problem = problemsOf("{Table1['cnt'].sum() / 0}").get(0);

        assertThat(problem.rule()).isEqualTo(TemplateRule.DIVISION_BY_ZERO);
        assertThat(problem.fix()).contains("Leave it out");
    }

    @Test
    @DisplayName("render 는 여전히 첫 실패의 예외를 던진다 — 지적을 모으는 길은 fill 이다")
    void renderStillThrowsTheFirstFailure() {
        assertThatThrownBy(() -> renderer.render("{Table1['nope'].sum()} {Table1['cnt'] > 1}", ResultFixture.sample()))
                .isInstanceOf(TemplateEvalException.class)
                .extracting(e -> ((TemplateEvalException) e).rule()).isEqualTo(TemplateRule.UNKNOWN_COLUMN);
    }

    // ── 규칙 분류 — 던지는 곳이 OTHER 로 새면 부른 쪽은 고치는 법을 못 받는다 ──────────────────────────────

    private static Map<String, SqlResult> twoTables() {
        return ResultFixture.named("Table1", ResultFixture.sample().get("Table1"),
                "Table2", ResultFixture.sample().get("Table1"));
    }

    private static Stream<Arguments> rules() {
        Map<String, SqlResult> sample = ResultFixture.sample();
        Map<String, SqlResult> empty = ResultFixture.one("amt", ColumnType.DECIMAL);
        return Stream.of(
                Arguments.of("{Table1[Table1['cnt'] > 1]['amt'].sum()}", sample, TemplateRule.FRAME_OPERATION),
                Arguments.of("{Table1.groupby('city')['amt'].sum()}", sample, TemplateRule.FRAME_OPERATION),
                Arguments.of("{Table1['amt'].tolist()[0:2]}", sample, TemplateRule.SLICE_OR_LAMBDA),
                Arguments.of("{Table1['nope'].sum()}", sample, TemplateRule.UNKNOWN_COLUMN),
                Arguments.of("{nope}", sample, TemplateRule.UNKNOWN_NAME),
                Arguments.of("{df['cnt'].sum()}", twoTables(), TemplateRule.TABLE_NOT_SPECIFIED),
                Arguments.of("{Table1['city'].sum()}", sample, TemplateRule.NOT_A_NUMBER),
                Arguments.of("{Table1['amt'].sum():x}", sample, TemplateRule.FORMAT_SPEC),
                Arguments.of("{Table1['amt'].iloc[9]}", sample, TemplateRule.POSITION_OUT_OF_RANGE),
                Arguments.of("{Table1['amt'].mean()}", empty, TemplateRule.EMPTY_AGGREGATE),
                Arguments.of("{Table1}", sample, TemplateRule.NOT_A_VALUE),
                Arguments.of("{Table1['cnt'].sum() / 0}", sample, TemplateRule.DIVISION_BY_ZERO),
                Arguments.of("{Table1['amt'].sum() - Table1['cnt'].sum() / Table1['amt'].sum() * 100:.1f}", sample,
                        TemplateRule.MISSING_PARENTHESES),
                Arguments.of("{Table1['amt'].sum() - 100 * Table1['cnt'].sum() / Table1['cnt'].sum()}", sample,
                        TemplateRule.MISSING_PARENTHESES),
                Arguments.of("{Table1.foo()}", sample, TemplateRule.SYNTAX),
                Arguments.of("{round(}", sample, TemplateRule.SYNTAX),
                Arguments.of("{}", sample, TemplateRule.SYNTAX));
    }

    @ParameterizedTest(name = "{0} → {2}")
    @MethodSource("rules")
    @DisplayName("틀린 구멍은 그 규칙으로 분류되고 OTHER 로 새지 않는다")
    void eachKindOfMistakeLandsInItsRule(String template, Map<String, SqlResult> tables, TemplateRule expected) {
        List<TemplateProblem> problems = renderer.fill(template, tables).problems();

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).rule()).isEqualTo(expected).isNotEqualTo(TemplateRule.OTHER);
        assertThat(problems.get(0).fix()).isNotBlank();
    }

    // ── 고친 예는 스스로 채워져야 한다 — 틀린 예는 부른 쪽을 같은 벽으로 되돌려 보낸다 ───────────────────

    private static SqlResult table(List<ColumnHeader> columns, Object[]... rows) {
        return new SqlResult(columns, List.of(rows));
    }

    private static Map<String, Map<String, SqlResult>> shapes() {
        ColumnHeader label = new ColumnHeader("label", ColumnType.OTHER);
        ColumnHeader amt = new ColumnHeader("amt", ColumnType.OTHER);
        Object[][] rows = {{"a", new BigDecimal("1.50")}, {"b", new BigDecimal("2.50")}};
        Map<String, Map<String, SqlResult>> shapes = new LinkedHashMap<>();
        shapes.put("텍스트가 앞", Map.of("table1", table(List.of(label, amt), rows)));
        shapes.put("수가 앞", Map.of("table1", table(List.of(amt, label),
                new Object[]{new BigDecimal("1.50"), "a"}, new Object[]{new BigDecimal("2.50"), "b"})));
        shapes.put("텍스트만", Map.of("table1", table(List.of(label), new Object[]{"a"}, new Object[]{"b"})));
        shapes.put("행 없음", Map.of("table1", table(List.of(label, amt))));
        shapes.put("행 하나", Map.of("table1", table(List.of(label, amt), rows[0])));
        shapes.put("표 둘", ResultFixture.named("table1", table(List.of(label, amt), rows),
                "table2", table(List.of(amt, label),
                        new Object[]{new BigDecimal("1.50"), "a"}, new Object[]{new BigDecimal("2.50"), "b"})));
        return shapes;
    }

    private static final List<String> MISTAKES = List.of(
            "{table1[table1['amt'] > 1]['amt'].sum()}", "{table1['amt'].tolist()[0:2]}", "{table1['nope'].sum()}",
            "{table1['amout'].sum()}", "{nope}", "{table1}", "{table1['amt'].sum():x}", "{table1['amt'].iloc[9]}",
            "{table1['label'].sum()}", "{table1.foo()}", "{round(}", "{len(df)}", "{df['amt'].sum()}");

    @Test
    @DisplayName("어떤 표 모양에서든 지적에 붙은 고친 예는 그 표에서 오류 없이 채워진다")
    void everyExampleFillsOnItsOwnTables() {
        int examples = 0;
        for (Map.Entry<String, Map<String, SqlResult>> shape : shapes().entrySet()) {
            for (String mistake : MISTAKES) {
                for (TemplateProblem problem : renderer.fill(mistake, shape.getValue()).problems()) {
                    if (problem.example() == null) {
                        continue;
                    }
                    examples++;
                    assertThat(renderer.fill(problem.example(), shape.getValue()).problems())
                            .as("%s | %s | %s → %s", shape.getKey(), mistake, problem.rule(), problem.example())
                            .isEmpty();
                }
            }
        }
        // 모두 null 이라 통과하는 것을 막는다 — 대부분의 지적은 예를 낸다.
        assertThat(examples).isGreaterThan(40);
    }

    @Test
    @DisplayName("행이 없는 표에서는 위치로 꺼내는 예를 내지 않는다")
    void noPositionalExampleOnAnEmptyTable() {
        List<TemplateProblem> problems = renderer.fill("{table1[table1['amt'] > 1]['amt'].iloc[0]}",
                shapes().get("행 없음")).problems();

        assertThat(problems).extracting(TemplateProblem::example).containsOnlyNulls();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "{Table1['cnt'][3000000000]}", "{round(1.5, 10**10)}", "{round(1.5, 100000000)}",
            "{1e+}", "{Table1['cnt'].sum():.99999999999f}", "{Table1['cnt'].sum():.100000000f}"})
    @DisplayName("모델이 쓴 범위 밖 위치·자릿수·깨진 지수는 자바 예외가 아니라 고칠 수 있는 문제로 보고된다")
    void oversizedInputsBecomeProblems(String template) {
        assertThat(problemsOf(template)).hasSize(1);
    }
}
