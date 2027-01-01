package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.JoinExprSynthesizer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — `JoinExprSynthesizer` 의 SQL fragment 합성 알고리즘. v1.6.0 single-expr
 *          schema 로 통합되기 전 legacy join 데이터 (column pair / composite columns) 가
 *          import 될 때 expr 로 변환하는 경로의 contract.
 *            (1) `synthesize`: column pair → `A.col = B.col` 형식. composite (`["a1","a2"]` /
 *                `["b1","b2"]`) → `AND` 로 페어 페어 결합. 한쪽 list 가 더 길면 *짧은 쪽 길이* 로
 *                truncate (LLM 가 잘못된 column 갯수 보내도 silent fail).
 *            (2) `synthesize` returns null: model 이름 누락 / column 누락 / 빈 list — 명시적
 *                null 반환 (caller 가 fallback 인식)
 *            (3) `combine(synthExpr, oldExpr)`: 두 fragment 가 모두 있으면 `(synth) AND (old)`
 *                로 wrap (precedence 보호). 한쪽만 있으면 trim 후 반환. 둘 다 비어있으면 null.
 *            (4) `parseColumns`: plain string / `["a","b"]` double-quoted / `['a','b']` single-
 *                quoted / null / empty / `[]` 모두 받아서 List<String> 으로 정규화. JSON
 *                parser 가 single-quote 표준 따르지 않는 한계 보강.
 */
public class JoinExprSynthesizerTest {

    // ── synthesize ──

    @Test
    public void synthesize_singleColumnPair() {
        String r = JoinExprSynthesizer.synthesize("Orders", "Products", "product_id", "id");
        assertThat(r).isEqualTo("Orders.product_id = Products.id");
    }

    @Test
    public void synthesize_compositeColumnsBracketStyle() {
        String r = JoinExprSynthesizer.synthesize("A", "B",
                "[\"a1\",\"a2\"]", "[\"b1\",\"b2\"]");
        assertThat(r).isEqualTo("A.a1 = B.b1 AND A.a2 = B.b2");
    }

    @Test
    public void synthesize_returnsNull_whenFromModelMissing() {
        assertThat(JoinExprSynthesizer.synthesize(null, "B", "c", "c")).isNull();
        assertThat(JoinExprSynthesizer.synthesize("", "B", "c", "c")).isNull();
    }

    @Test
    public void synthesize_returnsNull_whenColumnsMissing() {
        assertThat(JoinExprSynthesizer.synthesize("A", "B", null, "c")).isNull();
        assertThat(JoinExprSynthesizer.synthesize("A", "B", "c", null)).isNull();
        assertThat(JoinExprSynthesizer.synthesize("A", "B", "[]", "[]")).isNull();
    }

    @Test
    public void synthesize_pairsToShorterListLength() {
        String r = JoinExprSynthesizer.synthesize("A", "B",
                "[\"a1\",\"a2\",\"a3\"]", "[\"b1\",\"b2\"]");
        assertThat(r).isEqualTo("A.a1 = B.b1 AND A.a2 = B.b2");
    }

    // ── combine ──

    @Test
    public void combine_bothPresent_wrapsAndJoins() {
        String r = JoinExprSynthesizer.combine("A.a = B.b", "A.flag = 1");
        assertThat(r).isEqualTo("(A.a = B.b) AND (A.flag = 1)");
    }

    @Test
    public void combine_synthOnly_returnsSynth() {
        assertThat(JoinExprSynthesizer.combine("A.a = B.b", null)).isEqualTo("A.a = B.b");
        assertThat(JoinExprSynthesizer.combine("A.a = B.b", "  ")).isEqualTo("A.a = B.b");
    }

    @Test
    public void combine_oldExprOnly_returnsTrimmedExpr() {
        assertThat(JoinExprSynthesizer.combine(null, "  A.a = B.b  ")).isEqualTo("A.a = B.b");
        assertThat(JoinExprSynthesizer.combine("", "A.a = B.b")).isEqualTo("A.a = B.b");
    }

    @Test
    public void combine_bothEmpty_returnsNull() {
        assertThat(JoinExprSynthesizer.combine(null, null)).isNull();
        assertThat(JoinExprSynthesizer.combine("", "")).isNull();
        assertThat(JoinExprSynthesizer.combine("  ", "  ")).isNull();
    }

    // ── parseColumns ──

    @Test
    public void parseColumns_plainString() {
        assertThat(JoinExprSynthesizer.parseColumns("col_a")).containsExactly("col_a");
    }

    @Test
    public void parseColumns_bracketStyleQuoted() {
        assertThat(JoinExprSynthesizer.parseColumns("[\"a\",\"b\"]")).containsExactly("a", "b");
    }

    @Test
    public void parseColumns_bracketStyleSingleQuoted() {
        assertThat(JoinExprSynthesizer.parseColumns("['a','b']")).containsExactly("a", "b");
    }

    @Test
    public void parseColumns_emptyOrNull() {
        assertThat(JoinExprSynthesizer.parseColumns(null)).isEmpty();
        assertThat(JoinExprSynthesizer.parseColumns("")).isEmpty();
        assertThat(JoinExprSynthesizer.parseColumns("[]")).isEmpty();
    }
}
