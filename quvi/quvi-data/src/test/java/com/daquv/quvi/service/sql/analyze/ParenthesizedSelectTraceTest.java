package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident (2026-11-03, Eval 24·29·34·36·42) — 코드 컬럼을 펴는 Expression 을 부를 수 있게 켜자
 * pred 의 코드값이 이름으로 바뀌지 않아 gold 와 갈렸다. {@code EXPRESSION('name')} 은 값을 괄호로 싸서 펴는데,
 * 별칭 되짚기가 괄호에서 멈춰 같은 식이 직접 쓰면 역매핑되고 부르면 코드값으로 남았다. 손으로 쓴 괄호도 같았다.
 *
 * <p>괄호는 값을 바꾸지 않는다 — 결과 컬럼의 원천도, 비교 자리의 컬럼도 괄호 안의 식이 정한다.
 *
 * Rule: CM-I7, CM-I18
 */
@DisplayName("괄호로 싼 컬럼·식 — 별칭 되짚기와 비교 자리")
class ParenthesizedSelectTraceTest {

    private static final String CASE_BODY =
            "CASE WHEN TB_PLAN.BRANCH_CD = '3' AND TB_PLAN.ONLINE_BRANCH_CD = '4' THEN '4' "
                    + "ELSE TB_PLAN.BRANCH_CD END";

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "TB_PLAN",
                            "node_relation", Map.of("alias", "TB_PLAN"),
                            "columns", List.of())),
            "expressions", List.of(
                    expression("branch_code", CASE_BODY),
                    expression("branch_raw", "TB_PLAN.BRANCH_CD")));

    private static Map<String, Object> expression(String name, String expr) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("expr", expr);
        e.put("referenceable", true);
        return e;
    }

    private static SqlAnalyzer.Analysis analyze(String sql) {
        return SqlAnalyzer.analyze(sql, "oracle", MANIFEST, true);
    }

    @Test
    @DisplayName("괄호로 싼 컬럼·CASE 는 괄호 없이 쓴 것과 같은 원천으로 되짚힌다")
    void parenthesesDoNotHideTheSource() {
        assertThat(SelectAliasTrace.extract(SqlAst.parseOne(
                "SELECT (A.BRANCH_CD) AS RC, ((A.BRANCH_CD)) AS RC2 FROM TB_ORDER A", Dialect.of("oracle"))))
                .containsEntry("rc", "BRANCH_CD")
                .containsEntry("rc2", "BRANCH_CD");
        assertThat(SelectAliasTrace.extractCodeValueTrace(SqlAst.parseOne(
                "SELECT (CASE WHEN A.ONLINE_YN = 'Y' THEN '4' ELSE A.BRANCH_CD END) AS RC FROM TB_ORDER A",
                Dialect.of("oracle"))))
                .containsEntry("rc", "BRANCH_CD");
    }

    @Test
    @DisplayName("괄호는 되짚기 깊이를 쓰지 않는다 — 겹이 깊어도 원천까지 간다")
    void parenthesesDoNotSpendDepth() {
        String deep = "(".repeat(12) + "A.BRANCH_CD" + ")".repeat(12);
        assertThat(SelectAliasTrace.extract(SqlAst.parseOne(
                "SELECT " + deep + " AS RC FROM TB_ORDER A", Dialect.of("oracle"))))
                .containsEntry("rc", "BRANCH_CD");
    }

    @Test
    @DisplayName("Masking 되짚기는 괄호 안의 CASE 를 여전히 되짚지 못한 파생식으로 본다")
    void maskingStillTreatsAParenthesizedCaseAsDerived() {
        assertThat(SelectAliasTrace.extractForMasking(SqlAst.parseOne(
                "SELECT (CASE WHEN A.ONLINE_YN = 'Y' THEN '4' ELSE A.BRANCH_CD END) AS RC FROM TB_ORDER A",
                Dialect.of("oracle"))))
                .containsEntry("rc", "");
    }

    @Test
    @DisplayName("EXPRESSION() 으로 부른 값은 본문을 직접 쓴 SQL 과 같은 원천으로 되짚힌다")
    void aCalledExpressionTracesLikeItsWrittenBody() {
        String from = " FROM TB_ORDER r JOIN TB_PLAN p ON r.BRANCH_CD = p.BRANCH_CD";
        String written = CASE_BODY.replace("TB_PLAN.", "p.");
        SqlAnalyzer.Analysis direct = analyze("SELECT " + written + " AS 지점코드, COUNT(*) AS n" + from
                + " GROUP BY " + written);
        SqlAnalyzer.Analysis called = analyze("SELECT EXPRESSION('branch_code') AS 지점코드, COUNT(*) AS n" + from
                + " GROUP BY EXPRESSION('branch_code')");

        assertThat(called.expressionRejection()).isNull();
        assertThat(called.rewrittenSql()).contains("(" + written + ") AS 지점코드");
        assertThat(called.codeValueTrace()).isEqualTo(direct.codeValueTrace()).containsEntry("지점코드", "BRANCH_CD");

        SqlAnalyzer.Analysis raw = analyze("SELECT EXPRESSION('branch_raw') AS rc" + from);
        assertThat(raw.selectAliasTrace()).containsEntry("rc", "BRANCH_CD");
        assertThat(raw.selectSourceTables()).containsEntry("rc", "TB_PLAN");
    }

    @Test
    @DisplayName("컬럼 쪽에 괄호를 싼 비교도 비교 자리이고, 값만 갈아 끼운다")
    void aParenthesizedColumnIsStillAComparisonSite() {
        assertThat(ComparisonSites.extract(SqlAst.parseOne(
                "SELECT 1 FROM TB_ORDER A WHERE (A.BRANCH_CD) = '서울' AND 'X' = ((A.B)) "
                        + "AND (A.C) IN ('가', '나') AND (A.D) LIKE '부%'", Dialect.of("oracle")), Dialect.of("oracle")))
                .extracting(s -> s.column().column() + " " + s.op() + " " + s.literals())
                .containsExactly("BRANCH_CD EQ [서울]", "B EQ [X]", "C IN [가, 나]", "D LIKE [부%]");

        String sql = "SELECT 1 FROM TB_ORDER A WHERE (A.BRANCH_CD) = '서울' AND (A.D) LIKE '부%'";
        Expression parsed = SqlAst.parseOne(sql, Dialect.of("oracle"));
        SqlRewrite rewrite = SqlRewrite.of(sql);
        ComparisonSites.apply(parsed, rewrite, Map.of(0, List.of("1"), 1, List.of("3")), Dialect.of("oracle"));
        assertThat(rewrite.apply())
                .isEqualTo("SELECT 1 FROM TB_ORDER A WHERE (A.BRANCH_CD) = '1' AND (A.D) LIKE '부%'");
    }

    @Test
    @DisplayName("EXPRESSION() 으로 부른 컬럼을 이름과 비교하면 본문을 직접 쓴 것과 같은 자리가 된다")
    void aCalledColumnComparedToANameIsASite() {
        String from = " FROM TB_ORDER r JOIN TB_PLAN p ON r.BRANCH_CD = p.BRANCH_CD";
        SqlAnalyzer.Analysis direct = analyze("SELECT COUNT(*) AS n" + from + " WHERE p.BRANCH_CD = '서울'");
        SqlAnalyzer.Analysis called = analyze("SELECT COUNT(*) AS n" + from + " WHERE EXPRESSION('branch_raw') = '서울'");

        assertThat(called.expressionRejection()).isNull();
        assertThat(called.comparisonSites())
                .extracting(s -> s.column().table() + "." + s.column().column() + " " + s.literals())
                .containsExactly("TB_PLAN.BRANCH_CD [서울]")
                .isEqualTo(direct.comparisonSites().stream()
                        .map(s -> s.column().table() + "." + s.column().column() + " " + s.literals()).toList());
    }
}
