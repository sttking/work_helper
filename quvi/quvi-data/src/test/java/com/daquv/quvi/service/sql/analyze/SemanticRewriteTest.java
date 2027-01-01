package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 부를 수 있게 켠 expression 은 {@code EXPRESSION('name')} 자리에서 그 본문으로 펴지고, 본문의
 * 테이블 이름은 부르는 SQL 의 별칭이 되며, 펴지 못하면 문장 전체가 실행되지 않는다. 이름을 컬럼 자리에 그냥 쓴 것은
 * 펴지 않는다.
 *
 * Rule: SL-I2, SL-I24, SL-I25, SL-I26
 */
@DisplayName("SL 치환 — EXPRESSION() 펼치기")
class SemanticRewriteTest {

    private static Map<String, Object> expression(String name, String expr, boolean referenceable) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("expr", expr);
        if (referenceable) e.put("referenceable", true);
        return e;
    }

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    Map.of("name", "TB_PROD",
                            "node_relation", Map.of("alias", "TB_PROD"),
                            "columns", List.of(Map.of("name", "brch_cd", "column", "brch_cd"))),
                    Map.of("name", "AcctTransaction",
                            "node_relation", Map.of("alias", "T002M235"),
                            "columns", List.of(Map.of("name", "amount", "column", "AMT"))),
                    Map.of("name", "TB_BRCH",
                            "node_relation", Map.of("alias", "TB_BRCH"),
                            "columns", List.of()),
                    Map.of("name", "ORDERS",
                            "node_relation", Map.of("alias", "ORDERS", "schema_name", "SALES"),
                            "columns", List.of())),
            "expressions", List.of(
                    expression("fin_customer", "FIN.CUST.x = 1 AND db1.FIN.CUST.y = 2", true),
                    expression("old_order", "OLD.ORDERS.x = 1", true),
                    expression("closed_branch", "/* closed by notice */ '0010', '0142', '1582'", true),
                    expression("active_product",
                            "/* on sale, open branch */ TB_PROD.sale_stat_cd = '01' OR TB_PROD.spcl_yn = 'Y'", true),
                    expression("open_product",
                            "TB_PROD.sale_stat_cd = '01' AND TB_PROD.brch_cd NOT IN (EXPRESSION('closed_branch'))", true),
                    expression("product_group",
                            "CASE WHEN TB_PROD.prod_dv_cd IN ('10', '11') THEN 'Deposit' ELSE 'Other' END", true),
                    expression("total_amount", "SUM(AcctTransaction.amount)", true),
                    expression("large_transaction", "T002M235.AMT >= 1000000", true),
                    expression("loan_balance", "SUM(TB_PROD.bal_amt)", false),
                    expression("loop_a", "TB_PROD.a = 1 AND EXPRESSION('loop_b')", true),
                    expression("loop_b", "TB_PROD.b = 1 AND EXPRESSION('loop_a')", true),
                    expression("deep_1", "TB_PROD.a = 1 AND EXPRESSION('deep_2')", true),
                    expression("deep_2", "TB_PROD.b = 1 AND EXPRESSION('deep_3')", true),
                    expression("deep_3", "TB_PROD.c = 1 AND EXPRESSION('deep_4')", true),
                    expression("deep_4", "TB_PROD.d = 1", true),
                    expression("above_average",
                            "TB_PROD.bal_amt > (SELECT AVG(TB_PROD.bal_amt) FROM TB_PROD)", true),
                    expression("has_branch",
                            "EXISTS (SELECT 1 FROM TB_BRCH WHERE TB_BRCH.brch_cd = TB_PROD.brch_cd)", true),
                    expression("on_sale", "TB_PROD.sale_stat_cd = '01'", true),
                    expression("unqualified_on_sale", "sale_stat_cd = '01'", true),
                    expression("On_Sale", "TB_PROD.sale_stat_cd = '02'", true)));

    private static SqlAnalyzer.Analysis analyze(String sql) {
        return SqlAnalyzer.analyze(sql, "postgres", MANIFEST, true);
    }

    @Nested
    @DisplayName("펴 넣기")
    class Expansion {

        @Test
        @DisplayName("조건은 괄호로 싸여 들어가고 테이블 이름이 부르는 SQL 의 별칭이 된다")
        void conditionIsParenthesizedAndBoundToTheAlias() {
            SqlAnalyzer.Analysis analysis = analyze(
                    "SELECT p.prod_cd FROM TB_PROD p WHERE EXPRESSION('active_product') AND p.area_cd = '02'");

            assertThat(analysis.expressionRejection()).isNull();
            assertThat(analysis.rewrittenSql()).isEqualTo(
                    "SELECT p.prod_cd FROM TB_PROD p WHERE (p.sale_stat_cd = '01' OR p.spcl_yn = 'Y') AND p.area_cd = '02'");
        }

        @Test
        @DisplayName("안쪽 호출까지 편다 — 목록은 IN 의 괄호 안에 그대로 들어간다")
        void nestedListExpandsInsideIn() {
            SqlAnalyzer.Analysis analysis = analyze(
                    "SELECT p.prod_cd FROM TB_PROD p WHERE EXPRESSION('open_product')");

            assertThat(analysis.rewrittenSql()).isEqualTo(
                    "SELECT p.prod_cd FROM TB_PROD p WHERE (p.sale_stat_cd = '01' AND p.brch_cd NOT IN ('0010', '0142', '1582'))");
        }

        @Test
        @DisplayName("SELECT 와 GROUP BY 의 같은 호출은 글자까지 같은 식이 된다")
        void selectAndGroupByExpandIdentically() {
            SqlAnalyzer.Analysis analysis = analyze(
                    "SELECT EXPRESSION('product_group') AS grp, COUNT(*) FROM TB_PROD p GROUP BY EXPRESSION('product_group')");

            String body = "(CASE WHEN p.prod_dv_cd IN ('10', '11') THEN 'Deposit' ELSE 'Other' END)";
            assertThat(analysis.rewrittenSql()).isEqualTo(
                    "SELECT " + body + " AS grp, COUNT(*) FROM TB_PROD p GROUP BY " + body);
        }

        @Test
        @DisplayName("피연산자 없는 CASE 의 WHEN 은 조건 자리다 — 조건이 펴진다")
        void conditionExpandsInSearchedCaseWhen() {
            SqlAnalyzer.Analysis analysis = analyze(
                    "SELECT CASE WHEN EXPRESSION('active_product') THEN 1 END FROM TB_PROD p");

            assertThat(analysis.rewrittenSql()).isEqualTo(
                    "SELECT CASE WHEN (p.sale_stat_cd = '01' OR p.spcl_yn = 'Y') THEN 1 END FROM TB_PROD p");
        }

        @Test
        @DisplayName("단순 CASE 의 WHEN 은 값 자리다 — 값이 펴진다")
        void valueExpandsInSimpleCaseWhen() {
            SqlAnalyzer.Analysis analysis = analyze(
                    "SELECT CASE p.grp_nm WHEN EXPRESSION('product_group') THEN 1 END FROM TB_PROD p");

            assertThat(analysis.expressionRejection()).isNull();
            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT CASE p.grp_nm WHEN "
                    + "(CASE WHEN p.prod_dv_cd IN ('10', '11') THEN 'Deposit' ELSE 'Other' END) THEN 1 END FROM TB_PROD p");
        }

        @Test
        @DisplayName("본문의 model·element 이름도 물리 이름으로 바뀐다 — 본문은 agent 가 보는 이름으로 쓰여 있다")
        void bodyGoesThroughNameResolution() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT EXPRESSION('total_amount') FROM AcctTransaction a");

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT (SUM(a.AMT)) FROM T002M235 a");
            assertThat(analysis.appliedRewrites())
                    .extracting(SemanticRewrite.Applied::kind)
                    .contains("EXPRESSION", "COLUMN", "TABLE");
        }

        @Test
        @DisplayName("별칭 없이 쓴 테이블이면 테이블 이름 그대로 둔다")
        void unaliasedTableKeepsItsName() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT prod_cd FROM TB_PROD WHERE EXPRESSION('active_product')");

            assertThat(analysis.rewrittenSql()).isEqualTo(
                    "SELECT prod_cd FROM TB_PROD WHERE (TB_PROD.sale_stat_cd = '01' OR TB_PROD.spcl_yn = 'Y')");
        }

        @Test
        @DisplayName("서브쿼리 안의 호출은 그 서브쿼리에 없으면 바깥 SELECT 의 테이블에 붙는다")
        void bindsOutwardWhenTheInnerScopeLacksTheTable() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT p.prod_cd FROM TB_PROD p WHERE EXISTS "
                    + "(SELECT 1 FROM TB_BRCH b WHERE b.brch_cd = p.brch_cd AND EXPRESSION('active_product'))");

            assertThat(analysis.rewrittenSql()).contains("AND (p.sale_stat_cd = '01' OR p.spcl_yn = 'Y'))");
        }

        @Test
        @DisplayName("본문 안 서브쿼리가 세운 테이블은 본문의 것이라 바깥 별칭으로 바꾸지 않는다")
        void bodySubqueryTablesStayTheBodys() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT p.prod_cd FROM TB_PROD p WHERE EXPRESSION('has_branch')");

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT p.prod_cd FROM TB_PROD p WHERE "
                    + "(EXISTS (SELECT 1 FROM TB_BRCH WHERE TB_BRCH.brch_cd = p.brch_cd))");
        }

        @Test
        @DisplayName("본문 안 서브쿼리가 같은 테이블을 읽어도 서브쿼리 밖의 한정자는 부르는 SQL 의 별칭이 된다")
        void outerQualifierIsBoundWhenTheBodySubqueryReadsTheSameTable() {
            // 2026-11 incident: 서브쿼리의 FROM TB_PROD 때문에 바깥 TB_PROD.bal_amt 도 본문 것으로 보여 별칭으로 안 바뀌고,
            // 펼친 SQL 이 DB 에서 "missing FROM-clause entry" 로 깨졌다.
            SqlAnalyzer.Analysis analysis = analyze("SELECT p.prod_cd FROM TB_PROD p WHERE EXPRESSION('above_average')");

            assertThat(analysis.expressionRejection()).isNull();
            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT p.prod_cd FROM TB_PROD p WHERE "
                    + "(p.bal_amt > (SELECT AVG(TB_PROD.bal_amt) FROM TB_PROD))");
        }

        @Test
        @DisplayName("따옴표가 필요한 별칭은 부르는 SQL 이 쓴 따옴표째 들어간다")
        void quotedAliasKeepsItsQuotes() {
            assertThat(analyze("SELECT 1 FROM TB_PROD \"Prod\" WHERE EXPRESSION('deep_4')").rewrittenSql())
                    .isEqualTo("SELECT 1 FROM TB_PROD \"Prod\" WHERE (\"Prod\".d = 1)");
            assertThat(analyze("SELECT 1 FROM TB_PROD AS \"my prod\" WHERE EXPRESSION('deep_4')").rewrittenSql())
                    .isEqualTo("SELECT 1 FROM TB_PROD AS \"my prod\" WHERE (\"my prod\".d = 1)");
        }

        @Test
        @DisplayName("schema·catalog 까지 쓴 본문의 한정자는 통째로 별칭이 된다")
        void schemaQualifiedBodyIsReplacedWhole() {
            assertThat(analyze("SELECT 1 FROM FIN.CUST c WHERE EXPRESSION('fin_customer')").rewrittenSql())
                    .isEqualTo("SELECT 1 FROM FIN.CUST c WHERE (c.x = 1 AND c.y = 2)");
            assertThat(analyze("SELECT 1 FROM FIN.CUST WHERE EXPRESSION('fin_customer')").rewrittenSql())
                    .isEqualTo("SELECT 1 FROM FIN.CUST WHERE (CUST.x = 1 AND CUST.y = 2)");
        }

        @Test
        @DisplayName("schema 만 다른 같은 이름이 함께 있으면 본문이 쓴 schema 의 테이블에 붙는다")
        void schemaPicksBetweenSameNamedTables() {
            assertThat(analyze("SELECT 1 FROM HR.CUST h JOIN FIN.CUST f ON h.x = f.x WHERE EXPRESSION('fin_customer')")
                    .rewrittenSql()).endsWith("WHERE (f.x = 1 AND f.y = 2)");
            assertThat(analyze("SELECT 1 FROM HR.CUST JOIN FIN.CUST ON 1 = 1 WHERE EXPRESSION('fin_customer')")
                    .rewrittenSql()).endsWith("WHERE (FIN.CUST.x = 1 AND FIN.CUST.y = 2)");
        }

        @Test
        @DisplayName("한 문장에 같은 호출이 여럿이어도 각각 펴진다")
        void everyCallExpands() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT EXPRESSION('total_amount'), EXPRESSION('total_amount') "
                    + "FROM AcctTransaction a");

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT (SUM(a.AMT)), (SUM(a.AMT)) FROM T002M235 a");
        }
    }

    @Nested
    @DisplayName("건드리지 않는 것")
    class Untouched {

        @Test
        @DisplayName("expression 이름을 컬럼 자리에 그냥 쓰면 펴지 않는다 — 같은 이름의 컬럼일 수 있다")
        void bareNameIsAColumn() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT total_amount FROM AcctTransaction");

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT total_amount FROM T002M235");
            assertThat(analysis.appliedRewrites()).extracting(SemanticRewrite.Applied::kind)
                    .doesNotContain("EXPRESSION");
        }

        @Test
        @DisplayName("스키마를 붙인 호출은 고객 DB 의 같은 이름 함수다")
        void qualifiedCallIsTheCustomersFunction() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT FIN.EXPRESSION('x') FROM TB_PROD");

            assertThat(analysis.expressionRejection()).isNull();
            assertThat(analysis.rewrittenSql()).isNull();
        }

        @Test
        @DisplayName("문자열 안의 EXPRESSION(…) 글자는 호출이 아니다")
        void textInsideALiteralIsNotACall() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT 'EXPRESSION(''active_product'')' FROM TB_PROD");

            assertThat(analysis.expressionRejection()).isNull();
            assertThat(analysis.rewrittenSql()).isNull();
        }
    }

    @Nested
    @DisplayName("거부 — 고르지 않고 실행하지 않는다")
    class Rejections {

        private static String codeOf(String sql) {
            SqlAnalyzer.Analysis analysis = analyze(sql);
            assertThat(analysis.rewrittenSql()).isNull();
            assertThat(analysis.expressionRejection()).isNotNull();
            assertThat(analysis.expressionRejection().message()).isNotBlank();
            return analysis.expressionRejection().code();
        }

        @Test
        void unknownName() {
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('no_such')"))
                    .isEqualTo(ExpressionRejection.UNKNOWN);
        }

        @Test
        @DisplayName("Semantic Layer 를 싣지 못해도 호출은 DB 로 나가지 않고 거부된다")
        void noManifestStillRefusesTheCall() {
            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(
                    "SELECT 1 FROM TB_PROD p WHERE EXPRESSION('active_product')", "postgres", null, true);

            assertThat(analysis.rewrittenSql()).isNull();
            assertThat(analysis.expressionRejection()).isNotNull();
            assertThat(analysis.expressionRejection().code()).isEqualTo(ExpressionRejection.UNKNOWN);
            assertThat(SqlAnalyzer.analyze("SELECT 1 FROM TB_PROD p", "postgres", null, true)
                    .expressionRejection()).isNull();
        }

        @Test
        @DisplayName("접은 이름이 대소문자만 다른 expression 둘에 맞으면 어느 쪽도 펴지 않는다")
        void nameFoldsOntoTwoExpressions() {
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('on_sale')"))
                    .isEqualTo(ExpressionRejection.NAME_AMBIGUOUS);
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('ON_SALE')"))
                    .isEqualTo(ExpressionRejection.NAME_AMBIGUOUS);
        }

        @Test
        void switchedOff() {
            assertThat(codeOf("SELECT EXPRESSION('loan_balance') FROM TB_PROD p"))
                    .isEqualTo(ExpressionRejection.NOT_REFERENCEABLE);
        }

        @Test
        @DisplayName("저장 관문을 지나지 않고 켜진 본문이라도 테이블 이름 없는 컬럼이 있으면 부르는 SQL 의 같은 이름 컬럼에 붙이지 않는다")
        void unqualifiedColumnInTheBody() {
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('unqualified_on_sale')"))
                    .isEqualTo(ExpressionRejection.NOT_REFERENCEABLE);
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXISTS (SELECT 1 FROM TB_BRCH b "
                    + "WHERE b.brch_cd = p.brch_cd AND EXPRESSION('unqualified_on_sale'))"))
                    .isEqualTo(ExpressionRejection.NOT_REFERENCEABLE);
        }

        @Test
        @DisplayName("본문 서브쿼리 안의 테이블 이름 없는 컬럼은 그 서브쿼리의 것으로 정해질 때만 편다")
        void unqualifiedColumnInABodySubquery() {
            for (String owned : List.of(
                    "(SELECT MAX(brch_cd) FROM TB_PROD)",
                    "(SELECT MAX(BRCH_CD) FROM TB_PROD x)",
                    "(SELECT MAX(amount) FROM AcctTransaction)",
                    "(SELECT MAX(amt) FROM T002M235)",
                    "(SELECT MAX(n) FROM (SELECT COUNT(*) AS n FROM TB_PROD) q)",
                    "(WITH c AS (SELECT brch_cd AS b FROM TB_PROD) SELECT MAX(b) FROM c)",
                    "(SELECT COUNT(*) AS n FROM TB_PROD ORDER BY n)")) {
                assertThat(analyzeBody(owned).expressionRejection()).as(owned).isNull();
            }
            for (String stray : List.of(
                    "(SELECT MAX(prod_brch_cd) FROM TB_PROD)",
                    "(SELECT MAX(Amount) FROM AcctTransaction)",
                    "(SELECT MAX(brch_cd) FROM TB_PROD a JOIN AcctTransaction b ON a.x = b.x)",
                    "(SELECT MAX(brch_cd) FROM TB_PROD a, AcctTransaction b)",
                    "(SELECT brch_cd)",
                    "(SELECT MAX(brch_cd) FROM not_in_the_layer)",
                    "(SELECT MAX(brch_cd) FROM (SELECT COUNT(*) AS n FROM TB_PROD) q)",
                    "(SELECT MAX(brch_cd) FROM TB_PROD AS t(x))")) {
                ExpressionRejection rejection = analyzeBody(stray).expressionRejection();
                assertThat(rejection).as(stray).isNotNull();
                assertThat(rejection.code()).as(stray).isEqualTo(ExpressionRejection.NOT_REFERENCEABLE);
            }
        }

        private static SqlAnalyzer.Analysis analyzeBody(String body) {
            Map<String, Object> manifest = Map.of("semantic_tables", MANIFEST.get("semantic_tables"),
                    "expressions", List.of(expression("sub", body, true)));
            return SqlAnalyzer.analyze("SELECT EXPRESSION('sub') FROM TB_PROD p", "postgres", manifest, true);
        }

        @Test
        void notAQuotedName() {
            assertThat(codeOf("SELECT EXPRESSION(p.x) FROM TB_PROD p")).isEqualTo(ExpressionRejection.BAD_CALL);
            assertThat(codeOf("SELECT EXPRESSION('a', 'b') FROM TB_PROD p")).isEqualTo(ExpressionRejection.BAD_CALL);
        }

        @Test
        @DisplayName("목록은 IN 의 유일한 항목으로만")
        void listOutsideIn() {
            assertThat(codeOf("SELECT EXPRESSION('closed_branch') FROM TB_PROD p"))
                    .isEqualTo(ExpressionRejection.MISPLACED);
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE p.brch_cd IN ('9', EXPRESSION('closed_branch'))"))
                    .isEqualTo(ExpressionRejection.MISPLACED);
        }

        @Test
        @DisplayName("조건은 GROUP BY 에, 값은 WHERE 에 홀로 설 수 없다")
        void shapeMustFitTheSlot() {
            assertThat(codeOf("SELECT COUNT(*) FROM TB_PROD p GROUP BY EXPRESSION('active_product')"))
                    .isEqualTo(ExpressionRejection.MISPLACED);
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('product_group')"))
                    .isEqualTo(ExpressionRejection.MISPLACED);
        }

        @Test
        @DisplayName("조건은 단순 CASE 의 WHEN 에 설 수 없다 — 그 자리는 CASE 의 피연산자와 견줄 값이다")
        void conditionInSimpleCaseWhen() {
            assertThat(codeOf("SELECT CASE p.sale_stat_cd WHEN EXPRESSION('active_product') THEN 1 END FROM TB_PROD p"))
                    .isEqualTo(ExpressionRejection.MISPLACED);
        }

        @Test
        @DisplayName("본문의 테이블이 부르는 SQL 에 없으면")
        void tableMissing() {
            assertThat(codeOf("SELECT 1 FROM TB_BRCH b WHERE EXPRESSION('active_product')"))
                    .isEqualTo(ExpressionRejection.TABLE_MISSING);
        }

        @Test
        @DisplayName("본문이 물리 이름으로 썼어도 없는 테이블은 agent 가 아는 model 이름으로 알린다")
        void tableMissingNamesTheTable() {
            ExpressionRejection rejection = analyze("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('large_transaction')")
                    .expressionRejection();

            assertThat(rejection.message()).contains("AcctTransaction").doesNotContain("T002M235");
        }

        @Test
        @DisplayName("본문이 쓴 schema 와 다른 schema 의 같은 이름은 그 테이블이 아니다")
        void sameNameInAnotherSchemaIsMissing() {
            assertThat(codeOf("SELECT 1 FROM HR.CUST c WHERE EXPRESSION('fin_customer')"))
                    .isEqualTo(ExpressionRejection.TABLE_MISSING);
            // semantic table 의 schema 를 알면 부르는 SQL 이 schema 를 안 썼어도 가른다.
            assertThat(codeOf("SELECT 1 FROM ORDERS o WHERE EXPRESSION('old_order')"))
                    .isEqualTo(ExpressionRejection.TABLE_MISSING);
        }

        @Test
        @DisplayName("본문의 테이블이 부르는 SQL 에 둘이면 고르지 않는다")
        void tableAmbiguous() {
            assertThat(codeOf("SELECT 1 FROM TB_PROD p1 JOIN TB_PROD p2 ON p1.prod_cd = p2.prod_cd "
                    + "WHERE EXPRESSION('active_product')")).isEqualTo(ExpressionRejection.TABLE_AMBIGUOUS);
        }

        @Test
        @DisplayName("고리와 깊이 거부도 무엇을 고칠지 말한다")
        void cycleAndDepthSayWhatToFix() {
            assertThat(analyze("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('loop_a')").expressionRejection().message())
                    .contains("직접 써 넣습니다");
            assertThat(analyze("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('deep_1')").expressionRejection().message())
                    .contains("직접 써 넣습니다");
        }

        @Test
        void cycle() {
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('loop_a')")).isEqualTo(ExpressionRejection.CYCLE);
        }

        @Test
        @DisplayName("세 겹을 넘으면")
        void tooDeep() {
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('deep_1')"))
                    .isEqualTo(ExpressionRejection.TOO_DEEP);
        }

        @Test
        @DisplayName("한 문장에서 먼저 편 expression 을 더 깊은 사슬 안에서 다시 불러도 세 겹을 넘으면 거부한다")
        void tooDeepThroughAnAlreadyExpandedExpression() {
            assertThat(codeOf("SELECT 1 FROM TB_PROD p WHERE EXPRESSION('deep_3') AND EXPRESSION('deep_1')"))
                    .isEqualTo(ExpressionRejection.TOO_DEEP);
        }
    }
}
