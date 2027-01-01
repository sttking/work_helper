package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.SqlIdentifierRewriter.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — wrapper rename cascade 가 <b>바꿔야 할 것만</b> 바꾼다.
 *
 * <p>여기서 잠그는 셋은 전부 조용히 틀리는 종류다: 문자열 리터럴 안의 같은 텍스트를 건드리면
 * 데이터가 바뀌고, 다른 model 의 동명 컬럼을 건드리면 다른 질의가 되며, 바꾼 자리 밖 원문이
 * 달라지면 감사 로그에서 무엇이 이 rename 의 결과인지 가릴 수 없다. 셋 다 문법은 맞은 채로 나간다.
 *
 * <p>이 계약은 원격 {@code /sql/rename_identifier} 를 겨냥한 boundary 테스트가 잠그고 있었다.
 * 엔드포인트가 사라지면서 그 잠금이 여기로 왔다.
 *
 * Rule: SL-I38
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("식별자 rename — AST 로 자리를 고르고 원문을 편집한다")
class SqlIdentifierRewriterTest {

    @Mock
    private SlAnalyzerContext context;

    private SqlIdentifierRewriter rewriter;

    @BeforeEach
    void setUp() {
        when(context.resolveDialectForVersion(any())).thenReturn("postgres");
        rewriter = new SqlIdentifierRewriter(context);
    }

    private String rename(String sql, Kind kind, String from, String to, String scope) {
        return rewriter.renameInExpression(1L, sql, kind, from, to, scope == null ? List.of() : List.of(scope), List.of());
    }

    private String renameInJoin(String sql, Kind kind, String from, String to, String scope) {
        return rewriter.renameInJoin(1L, sql, kind, from, to, scope == null ? List.of() : List.of(scope), List.of());
    }

    @Test
    @DisplayName("element — 같은 텍스트라도 문자열 리터럴은 건드리지 않는다")
    void stringLiteralsAreNotTouched() {
        String rewritten = rename("SELECT 'old_col' AS label, old_col FROM users",
                Kind.COLUMN, "old_col", "new_col", "users");

        assertThat(rewritten).isEqualTo("SELECT 'old_col' AS label, new_col FROM users");
    }

    @Test
    @DisplayName("element — 한정자가 다른 model 이면 동명 컬럼을 보호한다")
    void aColumnOfAnotherTableIsProtected() {
        String sql = "SELECT u.dept_cd, o.dept_cd FROM users u JOIN orders o ON u.id = o.uid";

        assertThat(rename(sql, Kind.COLUMN, "dept_cd", "department_code", "u"))
                .isEqualTo("SELECT u.department_code, o.dept_cd FROM users u JOIN orders o ON u.id = o.uid");
    }

    @Test
    @DisplayName("element — scope 을 모르면 한정된 토큰은 손대지 않는다")
    void qualifiedTokensNeedAScope() {
        String sql = "SELECT u.dept_cd, dept_cd FROM users u";

        // 한정자 없는 쪽만 바뀐다 — 한정된 쪽이 어느 model 인지 판단할 근거가 없다.
        assertThat(rename(sql, Kind.COLUMN, "dept_cd", "dc", null))
                .isEqualTo("SELECT u.dept_cd, dc FROM users u");
    }

    @Test
    @DisplayName("element — 본문이 그 model 에 붙인 별칭으로 한정한 토큰도 바뀐다")
    void aliasOfTheScopeTableIsFollowed() {
        String join = "LEFT JOIN orders o ON o.amt_w = c.amt_w";

        assertThat(rewriter.renameInJoin(1L, join, Kind.COLUMN, "amt_w", "order_amount",
                List.of("orders", "TB_ORD"), List.of()))
                .isEqualTo("LEFT JOIN orders o ON o.order_amount = c.amt_w");
    }

    @Test
    @DisplayName("element — 물리 테이블 이름이나 그 별칭으로 한정한 토큰도 바뀐다")
    void physicalTableNameOfTheScopeTableIsFollowed() {
        List<String> scope = List.of("orders", "TB_ORD");

        assertThat(rewriter.renameInJoin(1L, "TB_ORD.amt_w = customers.amt_w", Kind.COLUMN,
                "amt_w", "order_amount", scope, List.of()))
                .isEqualTo("TB_ORD.order_amount = customers.amt_w");
        assertThat(rewriter.renameInJoin(1L, "INNER JOIN sales.TB_ORD t ON t.amt_w = customers.amt_w",
                Kind.COLUMN, "amt_w", "order_amount", scope, List.of()))
                .isEqualTo("INNER JOIN sales.TB_ORD t ON t.order_amount = customers.amt_w");
    }

    // 이름을 바꾸는 쪽은 orders, 같은 이름의 컬럼을 가진 다른 semantic table 은 visits 다.
    private String renameCustNo(String join) {
        return rewriter.renameInJoin(1L, join, Kind.COLUMN, "cust_no", "customer_no",
                List.of("orders", "TB_ORD"), List.of("visits", "tb_visit"));
    }

    @Test
    @DisplayName("한정자 없는 토큰 — 같은 이름을 가진 다른 semantic table 만 읽는 SELECT 의 것은 그대로다")
    void aBareColumnOfASelectReadingAnotherTableIsProtected() {
        assertThat(renameCustNo("LEFT JOIN (SELECT cust_no, MAX(dt) dt FROM visits GROUP BY cust_no) x"
                + " ON orders.cust_no = x.cust_no"))
                .isEqualTo("LEFT JOIN (SELECT cust_no, MAX(dt) dt FROM visits GROUP BY cust_no) x"
                        + " ON orders.customer_no = x.cust_no");
        assertThat(renameCustNo("orders.cust_no IN (SELECT cust_no FROM TB_VISIT v)"))
                .isEqualTo("orders.customer_no IN (SELECT cust_no FROM TB_VISIT v)");
        // 파생 테이블·CTE·집합 연산을 거쳐 읽어도 같다
        assertThat(renameCustNo("orders.cust_no IN (SELECT cust_no FROM (SELECT cust_no FROM visits) y)"))
                .isEqualTo("orders.customer_no IN (SELECT cust_no FROM (SELECT cust_no FROM visits) y)");
        assertThat(renameCustNo("WITH v AS (SELECT cust_no FROM visits), o AS (SELECT cust_no FROM orders)"
                + " SELECT 1 FROM t WHERE EXISTS (SELECT cust_no FROM v) AND EXISTS (SELECT cust_no FROM o)"))
                .isEqualTo("WITH v AS (SELECT cust_no FROM visits), o AS (SELECT customer_no FROM orders)"
                        + " SELECT 1 FROM t WHERE EXISTS (SELECT cust_no FROM v) AND EXISTS (SELECT customer_no FROM o)");
        assertThat(renameCustNo("orders.cust_no IN (SELECT cust_no FROM"
                + " (SELECT cust_no FROM visits UNION SELECT cust_no FROM visits) u)"))
                .isEqualTo("orders.customer_no IN (SELECT cust_no FROM"
                        + " (SELECT cust_no FROM visits UNION SELECT cust_no FROM visits) u)");
    }

    @Test
    @DisplayName("한정자 없는 토큰 — 바꾸는 semantic table 을 읽거나 그 이름이 안쪽 SELECT 에 없으면 바뀐다")
    void aBareColumnThatCanReadTheScopeTableIsRenamed() {
        assertThat(renameCustNo("visits.cust_no IN (SELECT cust_no FROM TB_ORD)"))
                .isEqualTo("visits.cust_no IN (SELECT customer_no FROM TB_ORD)");
        // stores 에는 cust_no 가 없다 — 토큰은 조각 바깥의 orders 를 읽는다
        assertThat(renameCustNo("EXISTS (SELECT 1 FROM stores s WHERE s.owner_no = cust_no)"))
                .isEqualTo("EXISTS (SELECT 1 FROM stores s WHERE s.owner_no = customer_no)");
    }

    @Test
    @DisplayName("model — 테이블 이름과 컬럼 한정자가 함께 바뀐다")
    void tableRenameMovesTableAndQualifier() {
        String sql = "SELECT orders.amt FROM sales.orders WHERE orders.id > 0";

        assertThat(rename(sql, Kind.TABLE, "orders", "order_fact", null))
                .isEqualTo("SELECT order_fact.amt FROM sales.order_fact WHERE order_fact.id > 0");
    }

    @Test
    @DisplayName("model — BigQuery 백틱 경로는 토큰째 다시 쓴다, 앞 칸을 잃지 않는다")
    void tableRenameKeepsTheBigQueryPath() {
        when(context.resolveDialectForVersion(any())).thenReturn("bigquery");

        assertThat(rename("SELECT a FROM `proj.sales.orders` o", Kind.TABLE, "orders", "order_fact", null))
                .isEqualTo("SELECT a FROM `proj.sales.order_fact` o");
    }

    @Test
    @DisplayName("바꾼 자리 밖은 원문 그대로다 — 주석·철자·서식")
    void everythingElseSurvivesByteForByte() {
        String sql = """
                SELECT  NVL(old_col, 'x')  /* 유지 */,
                        b
                FROM    users   -- 꼬리
                WHERE   old_col = 'old_col'""";

        String rewritten = rename(sql, Kind.COLUMN, "old_col", "new_col", null);

        assertThat(rewritten)
                .contains("NVL(")
                .contains("/* 유지 */")
                .contains("-- 꼬리")
                .contains("'old_col'")
                .contains("NVL(new_col, 'x')")
                .contains("WHERE   new_col = 'old_col'");
        assertThat(rewritten.lines().count()).isEqualTo(sql.lines().count());
    }

    @Test
    @DisplayName("인용된 식별자는 인용된 채로 바뀐다")
    void quotingIsPreserved() {
        assertThat(rename("SELECT \"Old Col\" FROM t", Kind.COLUMN, "Old Col", "New Col", null))
                .isEqualTo("SELECT \"New Col\" FROM t");
    }

    private String renameIn(String dialect, String sql, Kind kind, String from, String to, String scope) {
        when(context.resolveDialectForVersion(any())).thenReturn(dialect);
        return rename(sql, kind, from, to, scope);
    }

    // 맨이름으로 적으면 `SUM(orders.주문 금액)` 은 읽히지 않고, 조각이 `orders.주문 금액` 뿐이면 별칭 붙은 다른 컬럼이 된다.
    @Test
    @DisplayName("맨이름으로 읽히지 않는 새 이름은 그 방언의 인용 부호로 감싼다")
    void aNameUnreadableBareIsQuoted() {
        assertThat(renameIn("postgres", "SUM(orders.amount)", Kind.COLUMN, "amount", "주문 금액", "orders"))
                .isEqualTo("SUM(orders.\"주문 금액\")");
        assertThat(renameIn("postgres", "orders.amount", Kind.COLUMN, "amount", "주문 금액", "orders"))
                .isEqualTo("orders.\"주문 금액\"");
        assertThat(renameIn("mysql", "SUM(orders.amount)", Kind.COLUMN, "amount", "매출(원)", "orders"))
                .isEqualTo("SUM(orders.`매출(원)`)");
        assertThat(renameIn("oracle", "amount > 0", Kind.COLUMN, "amount", "where", null))
                .isEqualTo("\"where\" > 0");
        assertThat(renameIn("oracle", "SELECT orders.amt FROM sales.orders", Kind.TABLE, "orders", "주문 표", null))
                .isEqualTo("SELECT \"주문 표\".amt FROM sales.\"주문 표\"");
    }

    @Test
    @DisplayName("model — BigQuery 한 토큰 경로는 백틱 하나로 남고, 따로 쓴 한정자는 감싼다")
    void aNameUnreadableBareInABigQueryPath() {
        assertThat(renameIn("bigquery", "SELECT orders.a FROM `proj.sales.orders`", Kind.TABLE, "orders", "주문 표", null))
                .isEqualTo("SELECT `주문 표`.a FROM `proj.sales.주문 표`");
    }

    // 인용하면 대소문자가 이름의 일부가 된다 — 읽히는 이름까지 감싸면 다른 이름이 되는 방언이 있다.
    @Test
    @DisplayName("맨이름으로 읽히는 새 이름은 감싸지 않는다 — 대문자·한글·이름으로 읽히는 예약어")
    void aNameReadableBareStaysBare() {
        for (String dialect : List.of("oracle", "postgres", "snowflake", "bigquery", "mysql")) {
            for (String name : List.of("Net_Amount", "주문금액", "first", "MOD")) {
                assertThat(renameIn(dialect, "SUM(orders.amount)", Kind.COLUMN, "amount", name, "orders"))
                        .as(dialect)
                        .isEqualTo("SUM(orders." + name + ")");
            }
        }
    }

    @Test
    @DisplayName("점이 든 이름과 인용 식별자가 없는 방언은 적던 대로 적는다")
    void dottedNamesAndDialectsWithoutQuotesAreWrittenAsBefore() {
        assertThat(renameIn("bigquery", "SUM(orders.amt)", Kind.TABLE, "orders", "sales.orders", null))
                .isEqualTo("SUM(sales.orders.amt)");
        assertThat(renameIn("soql", "SUM(Amount)", Kind.COLUMN, "Amount", "주문 금액", null))
                .isEqualTo("SUM(주문 금액)");
    }

    @Test
    @DisplayName("바꿀 것이 없으면 원문을 그대로 돌려준다")
    void nothingToRenameReturnsTheSourceUnchanged() {
        String sql = "SELECT  a  /* 그대로 */ FROM t";

        assertThat(rename(sql, Kind.COLUMN, "zzz", "yyy", null)).isSameAs(sql);
    }

    // 2026-10-08 incident: agent 의 EditTable model rename 이 영향 목록까지는 보여 주고, confirm 에서
    // join 본문(INNER JOIN … ON …)을 온전한 문장으로 읽다 "'JOIN' 부터 읽지 못했다" 로 막혔다.
    @Test
    @DisplayName("join 조각 — JOIN 절로 저장된 본문도 model 이름이 바뀐다")
    void joinClauseFragmentIsRenamed() {
        String join = "INNER JOIN TB_ADW_CLN480M ON TB_ADW_CLN480M.CDN = TB_ADW_CLN05SM.CDN";

        assertThat(renameInJoin(join, Kind.TABLE, "TB_ADW_CLN05SM", "CARD_BASE", null))
                .isEqualTo("INNER JOIN TB_ADW_CLN480M ON TB_ADW_CLN480M.CDN = CARD_BASE.CDN");
    }

    @Test
    @DisplayName("join 조각 — 술어만 저장된 본문도 element 이름이 그 model 에서만 바뀐다")
    void joinPredicateFragmentIsRenamed() {
        String join = "orders.cust_id = customers.cust_id";

        assertThat(renameInJoin(join, Kind.COLUMN, "cust_id", "customer_id", "orders"))
                .isEqualTo("orders.customer_id = customers.cust_id");
    }

    @Test
    @DisplayName("expression 조각 — projection 만 저장된 본문도 바뀐다")
    void projectionFragmentIsRenamed() {
        assertThat(rename("SUM(orders.amt)", Kind.TABLE, "orders", "order_fact", null))
                .isEqualTo("SUM(order_fact.amt)");
    }

    @Test
    @DisplayName("조각 — 앞뒤 공백까지 원문 그대로 돌려준다")
    void surroundingWhitespaceSurvives() {
        String join = "\n  LEFT JOIN b ON b.id = a.id  \n";

        assertThat(renameInJoin(join, Kind.TABLE, "a", "a2", null))
                .isEqualTo("\n  LEFT JOIN b ON b.id = a2.id  \n");
    }

    @Test
    @DisplayName("조각 — 읽으려고 감싼 자리표시자는 원문이 아니라 바뀌지도 새어 나오지도 않는다")
    void wrapperPlaceholderIsNeverRewritten() {
        String join = "JOIN b ON b.id = 1";

        assertThat(renameInJoin(join, Kind.TABLE, JoinExprAnalyzer.WRAPPER_DUMMY_TABLE, "z", null))
                .isSameAs(join);
    }

    @Test
    @DisplayName("읽지 못한 SQL 은 조용히 통과시키지 않는다")
    void unparseableSqlIsRefused() {
        assertThatThrownBy(() -> rename("SELECT * FROM", Kind.COLUMN, "a", "b", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("읽지 못해");
    }

    @Test
    @DisplayName("빈 이름은 거절한다")
    void blankNamesAreRefused() {
        assertThatThrownBy(() -> rename("SELECT a FROM t", Kind.COLUMN, "  ", "b", null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> rename("SELECT a FROM t", Kind.COLUMN, "a", null, null))
                .isInstanceOf(BusinessException.class);
    }
}
