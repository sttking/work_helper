package com.daquv.quvi.service.answertemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

/**
 * 이 패키지 테스트들이 공유하는 결과표 조립기 — 테스트 클래스끼리 서로를 부르지 않게 한다.
 *
 * <p>{@link #evaluate}/{@link #render} 가 갈리는 지점이 중요하다: 렌더러는 실패를 <b>문구</b>로
 * 삼키고, 평가는 <b>예외</b>로 올린다. 실패의 종류를 보고 싶은 테스트는 평가를 쓴다.
 */
final class ResultFixture {

    private ResultFixture() {
    }

    // ── 표 ──────────────────────────────────────────────────────────────────

    /** 컬럼 하나짜리 표 {@code Table1}. */
    static Map<String, SqlResult> one(String column, ColumnType type, Object... values) {
        return Map.of("Table1", column(column, type, values));
    }

    static Map<String, SqlResult> ints(String column, long... values) {
        Object[] boxed = new Object[values.length];
        for (int i = 0; i < values.length; i++) {
            boxed[i] = (int) values[i];
        }
        return one(column, ColumnType.INTEGER, boxed);
    }

    static Map<String, SqlResult> decimals(String column, String... values) {
        Object[] boxed = new Object[values.length];
        for (int i = 0; i < values.length; i++) {
            boxed[i] = new BigDecimal(values[i]);
        }
        return one(column, ColumnType.DECIMAL, boxed);
    }

    static Map<String, SqlResult> strings(String column, String... values) {
        return one(column, ColumnType.VARCHAR, (Object[]) values);
    }

    static Map<String, SqlResult> doubles(String column, double... values) {
        Object[] boxed = new Object[values.length];
        for (int i = 0; i < values.length; i++) {
            boxed[i] = values[i];
        }
        return one(column, ColumnType.DOUBLE, boxed);
    }

    static SqlResult column(String name, ColumnType type, Object... values) {
        List<Object[]> rows = new ArrayList<>(values.length);
        for (Object value : values) {
            rows.add(new Object[]{value});
        }
        return new SqlResult(List.of(new ColumnHeader(name, type)), rows);
    }

    static Map<String, SqlResult> named(String name, SqlResult table, Object... more) {
        Map<String, SqlResult> tables = new LinkedHashMap<>();
        tables.put(name, table);
        for (int i = 0; i + 1 < more.length; i += 2) {
            tables.put((String) more[i], (SqlResult) more[i + 1]);
        }
        return tables;
    }

    /** 문법 테스트가 공유하는 표 하나 — cnt/amt/city 세 컬럼. */
    static Map<String, SqlResult> sample() {
        return Map.of("Table1", new SqlResult(
                List.of(new ColumnHeader("cnt", ColumnType.INTEGER),
                        new ColumnHeader("amt", ColumnType.DECIMAL, 10, 2),
                        new ColumnHeader("city", ColumnType.VARCHAR)),
                List.of(new Object[]{1, new BigDecimal("10.50"), "서울"},
                        new Object[]{2, new BigDecimal("20.25"), "부산"},
                        new Object[]{3, new BigDecimal("30.25"), "대구"})));
    }

    // ── 실행 ────────────────────────────────────────────────────────────────

    /** render 가 값을 못 채웠음을 문자열 하나로 — 단언을 한 줄로 쓰려고. */
    static final String FAILED = "<failed>";
    static final String DIVIDED_BY_ZERO = "<divided by zero>";

    /** 템플릿 전체 — 실패는 위 두 표지가 된다. */
    static String render(String template, Map<String, SqlResult> tables) {
        try {
            return new AnswerTemplateRenderer().render(template, tables).text();
        } catch (TemplateDivisionByZeroException e) {
            return DIVIDED_BY_ZERO;
        } catch (TemplateEvalException e) {
            return FAILED;
        }
    }

    /** 구멍 하나의 값을 문자열로 — 실패는 표지가 된다. */
    static String value(String expression, Map<String, SqlResult> tables) {
        return render("{" + expression + "}", tables);
    }

    /** 표지를 거치지 않는 평가 — 실패를 예외로 확인할 때. */
    static Object evaluate(String expression, Map<String, SqlResult> tables) {
        return new FormulaEvaluator(ResultTables.of(tables), SeedPromptLanguage.KOREAN).evaluate(FormulaParser.parse(expression));
    }
}
