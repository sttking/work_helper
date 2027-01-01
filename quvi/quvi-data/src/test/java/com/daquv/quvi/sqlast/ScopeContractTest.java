package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Table;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 이름 해소가 답해야 하는 질문들. 여기 잠긴 것이 깨지면 <b>CTE 이름이
 * 실테이블 목록에 새어 나가고</b>, 상관 서브쿼리의 바깥 별칭이 실소스로 오인된다 — 둘 다
 * 에러 없이 그럴듯한 답을 내므로 이 잠금이 유일한 신호다.
 */
@DisplayName("scope — 이름 해소")
class ScopeContractTest {

    private static Scope scopeOf(String sql) {
        return ScopeBuilder.build(SqlAst.parseOne(sql, Dialect.of("postgres")), Dialect.of("postgres")).orElseThrow();
    }

    @Test
    @DisplayName("CTE 이름은 실테이블이 아니다 — 파싱은 둘을 구분하지 못한다")
    void cteReferenceIsNotATable() {
        Scope root = scopeOf("WITH r AS (SELECT 1 AS z) SELECT z FROM r");

        assertThat(root.sources().get("r")).isInstanceOf(Scope.class);
        assertThat(root.soleTable()).as("소스가 파생이면 단일 실테이블이 아니다").isEmpty();
        // 이름은 테이블 자리에 있었으므로 tables 에는 담긴다 — 소스 판정과는 별개다.
        assertThat(root.tables()).extracting(Table::name).containsExactly("r");
    }

    /**
     * 2026-08-26 — {@code VALUES} 가 집합 연산의 가지로 오면 {@code (Select) query} 캐스트가
     * {@code ClassCastException} 을 냈다. RLS 경로에서는 그 예외가 "셰이핑 실패" 로 잡혀
     * 원본 SQL 이 권한 술어 없이 실행됐다.
     */
    @Test
    @DisplayName("VALUES 가 집합 연산의 가지여도 이름 해소가 터지지 않는다")
    void valuesBranchGetsItsOwnScope() {
        Scope root = scopeOf("VALUES (1) UNION SELECT * FROM x");

        assertThat(root.children()).as("양쪽 가지가 각자의 scope 다").hasSize(2);
        assertThat(root.children().get(0).tables()).as("VALUES 는 읽는 테이블이 없다").isEmpty();
    }

    @Test
    @DisplayName("FROM 의 VALUES 는 파생 테이블이지 실테이블이 아니다")
    void valuesInFromIsDerived() {
        Scope root = scopeOf("SELECT * FROM (VALUES (1, 2)) AS t(a, b)");

        assertThat(root.sources().get("t")).isInstanceOf(Scope.class);
        assertThat(root.tables()).as("VALUES 가 실테이블 목록에 새면 안 된다").isEmpty();
    }

    /**
     * 재귀 CTE 는 자기 이름이 자기 몸통에서 보인다. 안 심으면 그 자기 참조가 실테이블로 읽혀
     * <b>이 클래스가 막으려는 오인이 재귀 CTE 에서만 뚫린다</b>.
     */
    @Test
    @DisplayName("재귀 CTE 의 자기 참조는 실테이블이 아니다")
    void recursiveCteSeesItself() {
        Scope root = scopeOf("WITH RECURSIVE t(n) AS "
                + "(VALUES (1) UNION ALL SELECT n + 1 FROM t WHERE n < 100) SELECT SUM(n) FROM t");

        Scope body = root.children().get(0);
        assertThat(body.sources().get("t")).isInstanceOf(Scope.class);
        for (Scope scope : body.traverse()) {
            assertThat(scope.sources().get("t"))
                    .as("몸통 어디서든 t 는 CTE 다 — 실테이블로 읽히면 없는 테이블에 술어가 걸린다")
                    .isNotInstanceOf(Table.class);
        }
    }

    @Test
    @DisplayName("바깥에서 선언한 CTE 를 안쪽 블록이 참조해도 실테이블로 오인하지 않는다")
    void cteVisibleFromNestedBlocks() {
        Scope root = scopeOf(
                "WITH r AS (SELECT 1 AS z) "
                        + "SELECT * FROM (SELECT z FROM r AS alias_r) AS d");

        Scope derived = root.traverse().stream()
                .filter(scope -> scope.sources().containsKey("alias_r"))
                .findFirst()
                .orElseThrow();

        assertThat(derived.sources().get("alias_r")).isInstanceOf(Scope.class);
    }

    @Test
    @DisplayName("인용한 CTE 이름과 접은 이름이 다르면 실테이블이다 — 그 이름을 되짚어도 실테이블이 나온다")
    void cteNameIsMatchedAsTheDialectFoldsIt() {
        Scope physical = scopeOf("WITH \"ORDERS\" AS (SELECT 1 AS x) SELECT ORDERS.branch FROM ORDERS");
        assertThat(physical.sources()).containsOnlyKeys("ORDERS");
        assertThat(physical.resolve("ORDERS")).get().isInstanceOf(Table.class);

        assertThat(scopeOf("WITH Orders AS (SELECT 1 AS x) SELECT x FROM \"orders\"").sources().values())
                .as("postgres 는 인용 없는 이름을 소문자로 접는다").allMatch(Scope.class::isInstance);

        Dialect oracle = Dialect.of("oracle");
        Scope upper = ScopeBuilder.build(SqlAst.parseOne(
                "WITH \"orders\" AS (SELECT 1 AS x FROM dual) SELECT branch FROM orders", oracle), oracle).orElseThrow();
        assertThat(upper.resolve("orders")).as("oracle 은 대문자로 접는다").get().isInstanceOf(Table.class);
    }

    @Test
    @DisplayName("파생 테이블이 같은 별칭을 써도 실테이블 소스가 사라지지 않는다")
    void derivedTableDoesNotHideATableOfTheSameAlias() {
        assertThat(scopeOf("SELECT 1 FROM orders t, (SELECT 1 AS a) t").sources().values())
                .hasAtLeastOneElementOfType(Table.class);
        assertThat(scopeOf("WITH t AS (SELECT 1 AS a) SELECT a FROM (SELECT 2 AS a) t").sources())
                .as("파생 테이블의 별칭은 같은 이름의 CTE 를 가린다").containsOnlyKeys("t");
    }

    @Test
    @DisplayName("한정자는 조상 chain 으로 해소된다 — 상관 서브쿼리의 바깥 별칭")
    void correlatedQualifierResolvesThroughAncestors() {
        Scope root = scopeOf("SELECT a FROM t WHERE EXISTS (SELECT 1 FROM u WHERE u.x = t.y)");
        Scope inner = root.children().get(0);

        assertThat(inner.sources()).containsOnlyKeys("u");
        Optional<Object> outer = inner.resolve("t");
        assertThat(outer).get().isInstanceOf(Table.class);
        assertThat(((Table) outer.orElseThrow()).name()).isEqualTo("t");
        assertThat(inner.resolve("nowhere")).isEmpty();
    }

    @Test
    @DisplayName("LATERAL 우변은 파생 소스다 — 그 안의 테이블이 자식 scope 에 실리고 앞 소스를 본다")
    void lateralRightSideIsADerivedSource() {
        Scope root = scopeOf("SELECT * FROM t CROSS JOIN LATERAL (SELECT * FROM u WHERE u.x = t.y) l");

        assertThat(root.sources()).containsOnlyKeys("t", "l");
        assertThat(root.sources().get("l")).isInstanceOf(Scope.class);
        Scope lateral = (Scope) root.sources().get("l");
        assertThat(lateral.sources()).containsOnlyKeys("u");
        assertThat(lateral.resolve("t")).get().isInstanceOf(Table.class);
    }

    @Test
    @DisplayName("괄호로 묶은 조인의 첫 소스가 파생 테이블이거나 또 다른 묶음이어도 뒤에 이은 테이블이 소스로 실린다")
    void tablesJoinedAfterADerivedTableInParenthesesAreSources() {
        Scope derivedFirst = scopeOf("SELECT 1 FROM ((SELECT 1 AS one) d JOIN t ON true) AS j");
        assertThat(derivedFirst.sources()).containsOnlyKeys("d", "t");
        assertThat(derivedFirst.tables()).extracting(Table::name).containsExactly("t");

        assertThat(scopeOf("SELECT 1 FROM ((a JOIN b ON true) JOIN c ON true)").tables())
                .extracting(Table::name).containsExactly("a", "b", "c");
        assertThat(scopeOf("SELECT 1 FROM ((SELECT 1 AS one)) AS d").sources()).containsOnlyKeys("d");
    }

    @Test
    @DisplayName("소스가 실테이블 하나일 때만 무수식 컬럼의 소속을 단정한다")
    void soleTableOnlyWhenUnambiguous() {
        assertThat(scopeOf("SELECT a FROM t").soleTable()).get()
                .extracting(Table::name).isEqualTo("t");
        assertThat(scopeOf("SELECT 1 FROM a JOIN b ON a.x = b.x").soleTable())
                .as("조인이면 스키마 없이 못 푼다").isEmpty();
    }

    @Test
    @DisplayName("별칭이 소스 이름이다 — 실이름이 아니라")
    void aliasIsTheSourceName() {
        Scope root = scopeOf("SELECT a FROM sales.orders AS o");

        assertThat(root.sources()).containsOnlyKeys("o");
        assertThat(((Table) root.sources().get("o")).name()).isEqualTo("orders");
    }

    @Test
    @DisplayName("질의가 아니면 실패가 정상 경로다 — 예외가 아니라 empty")
    void nonQueryYieldsEmptyNotAnException() {
        assertThat(ScopeBuilder.build(SqlAst.parseOne("1 + 1", Dialect.of("postgres")), Dialect.of("postgres"))).isEmpty();
    }

    /**
     * 파서는 CTE 본문을 문장으로 읽어 식 하나도 받는다. 그 본문이 {@code (Select) query} 캐스트에
     * 닿으면 {@code ClassCastException} 이 났다 — 폴백은 empty 만 기다린다.
     */
    @Test
    @DisplayName("CTE 본문이 질의가 아니면 예외가 아니라 empty")
    void nonQueryCteBodyYieldsEmpty() {
        Dialect postgres = Dialect.of("postgres");

        assertThat(ScopeBuilder.build(SqlAst.parseOne("WITH a AS (1 + 1) SELECT * FROM a", postgres), postgres)).isEmpty();
        assertThat(ScopeBuilder.build(SqlAst.parseOne(
                "SELECT * FROM t WHERE x IN (WITH a AS (1 + 1) SELECT * FROM a)", postgres), postgres))
                .as("안쪽 블록의 WITH 도 같다").isEmpty();
        assertThat(ScopeBuilder.build(SqlAst.parseOne("WITH a(n) AS (VALUES (1)) SELECT n FROM a", postgres), postgres))
                .as("VALUES 본문은 질의다").isPresent();
    }

    @Test
    @DisplayName("traverse 는 자식 먼저다 — 안쪽 블록이 바깥보다 앞선다")
    void traverseYieldsChildrenFirst() {
        Scope root = scopeOf("SELECT * FROM (SELECT a FROM t) AS d");

        assertThat(root.traverse()).hasSize(2);
        assertThat(root.traverse().get(0).sources()).containsOnlyKeys("t");
        assertThat(root.traverse().get(1)).isSameAs(root);
    }
}
