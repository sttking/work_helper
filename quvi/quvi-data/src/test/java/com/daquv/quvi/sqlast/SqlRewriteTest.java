package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 재작성은 <b>고친 자리 밖의 원문을 건드리지 않는다</b>.
 *
 * <p>재생성 방식이 조용히 지우던 것들이 여기 잠긴다: 주석 · 함수 이름의 원문 철자 · 대소문자 ·
 * 줄바꿈과 들여쓰기. 이것이 무너지면 고객이 감사 로그에서 자기 SQL 을 알아보지 못하고, 무엇이
 * 우리가 의도한 변경인지 가릴 수 없게 된다.
 */
@DisplayName("재작성 — 텍스트 구간 편집")
class SqlRewriteTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private static Select parse(String sql) {
        return (Select) SqlAst.parseOne(sql, POSTGRES);
    }

    @Test
    @DisplayName("식별자를 바꿔도 주석·철자·서식이 그대로 남는다")
    void renamingAnIdentifierLeavesEverythingElseByteIdentical() {
        String sql = """
                SELECT  NVL(a.dept_cd, 'x')  /* 부서 */,
                        b.amt          -- 금액
                FROM    sales.orders  a
                WHERE   a.dept_cd = '영업1팀'""";

        Select select = parse(sql);
        SqlRewrite rewrite = SqlRewrite.of(sql);
        for (Identifier identifier : select.findAll(Identifier.class)) {
            if ("dept_cd".equals(identifier.name())) {
                rewrite.replace(identifier, "department_code");
            }
        }
        String rewritten = rewrite.apply();

        assertThat(rewritten)
                .contains("NVL(")
                .contains("/* 부서 */")
                .contains("-- 금액")
                .contains("sales.orders  a")
                .contains("a.department_code")
                .doesNotContain("dept_cd");
        // 재생성이었다면 여기가 전부 한 줄로 접혔을 것이다.
        assertThat(rewritten.lines().count()).isEqualTo(sql.lines().count());
    }

    @Test
    @DisplayName("WHERE 가 있으면 기존 조건을 괄호로 감싼 뒤 AND 로 잇는다")
    void existingConditionIsParenthesizedBeforeConjoining() {
        String sql = "SELECT a FROM t WHERE x = 1 OR y = 2";

        String rewritten = SqlRewrite.of(sql).andPredicate(parse(sql), "dept = 'S'").apply();

        assertThat(rewritten).isEqualTo("SELECT a FROM t WHERE (x = 1 OR y = 2) AND (dept = 'S')");
        // 괄호가 없으면 `x = 1 OR (y = 2 AND …)` 이 되어 조건이 안 걸린 행이 새어 나간다.
        Select checked = parse(rewritten);
        assertThat(checked.where()).isNotNull();
    }

    @Test
    @DisplayName("WHERE 가 없으면 소스 목록 끝에 만들어 넣는다 — GROUP BY 앞이다")
    void whereIsCreatedAfterTheSourceList() {
        String withGroupBy = "SELECT dept, COUNT(*) FROM sales s JOIN dim d ON s.k = d.k GROUP BY dept";

        String rewritten = SqlRewrite.of(withGroupBy)
                .andPredicate(parse(withGroupBy), "s.region = 'KR'").apply();

        assertThat(rewritten).isEqualTo(
                "SELECT dept, COUNT(*) FROM sales s JOIN dim d ON s.k = d.k"
                        + " WHERE (s.region = 'KR') GROUP BY dept");
    }

    @Test
    @DisplayName("소스가 없는 질의에도 WHERE 를 붙일 자리가 있다")
    void whereCanBeAddedWithoutAFromClause() {
        String sql = "SELECT 1";

        assertThat(SqlRewrite.of(sql).andPredicate(parse(sql), "TRUE").apply())
                .isEqualTo("SELECT 1 WHERE (TRUE)");
    }

    @Test
    @DisplayName("질의 전체를 감쌀 때 꼬리 주석과 세미콜론이 밖으로 밀려나지 않는다")
    void wrappingTheWholeQueryKeepsTrailingTextInside() {
        String sql = "  SELECT * FROM t /* 원본 */ ;  ";

        assertThat(SqlRewrite.of(sql).wrapAll("SELECT * FROM (", ") AS bounded LIMIT 100").apply())
                .isEqualTo("  SELECT * FROM (SELECT * FROM t /* 원본 */) AS bounded LIMIT 100 ;  ");
    }

    @Test
    @DisplayName("부분 node 를 감싸는 것은 그 node 의 구간이다")
    void wrappingANodeUsesItsOwnSpan() {
        String sql = "SELECT a FROM t WHERE x = 1";
        Select select = parse(sql);

        assertThat(SqlRewrite.of(sql).wrap(select.where().node("this"), "NOT (", ")").apply())
                .isEqualTo("SELECT a FROM t WHERE NOT (x = 1)");
    }

    @Test
    @DisplayName("겹치는 편집은 조용히 합쳐지지 않고 거절된다")
    void overlappingEditsAreRefused() {
        String sql = "SELECT a.x FROM t";
        Select select = parse(sql);
        Expression column = select.projections().get(0);
        Identifier inner = column.findAll(Identifier.class).get(0);

        SqlRewrite rewrite = SqlRewrite.of(sql).replace(column, "b.y").replace(inner, "z");

        assertThatThrownBy(rewrite::apply)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("겹친다");
    }

    @Test
    @DisplayName("원문에 자리가 없는 node 는 편집할 수 없다")
    void handBuiltNodesCannotBeEdited() {
        Literal built = Literal.text("x");

        assertThatThrownBy(() -> SqlRewrite.of("SELECT 1").replace(built, "'y'"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("원문 구간");
    }

    @Test
    @DisplayName("편집이 없으면 원문 그대로 나온다")
    void noEditsMeansNoChange() {
        String sql = "SELECT  /* 그대로 */ 1";

        assertThat(SqlRewrite.of(sql).apply()).isEqualTo(sql);
    }

    @Test
    @DisplayName("한정된 테이블 이름만 바꾸고 별칭은 건드리지 않는다")
    void onlyTheTargetedSpanMoves() {
        String sql = "SELECT o.id FROM sales.orders AS o WHERE o.id > 0";
        Table table = parse(sql).findAll(Table.class).get(0);

        String rewritten = SqlRewrite.of(sql)
                .replace((Expression) table.node("this"), "orders_v2").apply();

        assertThat(rewritten).isEqualTo("SELECT o.id FROM sales.orders_v2 AS o WHERE o.id > 0");
    }
}
