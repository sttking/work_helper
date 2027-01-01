package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Add;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Includes;
import com.daquv.quvi.sqlast.exp.Interval;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Mul;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Sub;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Union;
import com.daquv.quvi.sqlast.exp.Var;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 우리가 배포하는 DB 의 <b>실제 문법</b>. 여기서 읽히지 않으면 SQL 편집기의
 * 문법 게이트가 정상 질의를 거절한다 — 고객에게는 "우리 SQL 이 틀렸다" 로 보이고, 우리에게는
 * 아무 신호도 남지 않는다.
 *
 * <p>상류 코퍼스와의 통과율은 {@code SqlGlotDiffIntegrationTest} 가 잰다. 여기는 비율이 아니라
 * <b>이 구문 하나하나</b>를 잠근다 — 통과율은 한둘 빠져도 눈에 안 띄기 때문이다.
 */
@DisplayName("sqlast 방언 문법 — 배포 DB 가 실제로 쓰는 것")
class SqlAstDialectGrammarTest {

    private static Expression parse(String sql, String dialect) {
        return SqlAst.parseOne(sql, Dialect.of(dialect));
    }

    /** 읽고 → 다시 써서 → 다시 읽었을 때 같은 트리인가. 재작성 경로가 질의를 바꾸지 않는다는 뜻. */
    private static void roundTrips(String sql, String dialectToken) {
        Dialect dialect = Dialect.of(dialectToken);
        Expression first = SqlAst.parseOne(sql, dialect);
        String regenerated = first.sql(dialect);

        assertThat(AstDump.of(SqlAst.parseOne(regenerated, dialect)))
                .as("%s → %s", sql, regenerated)
                .isEqualTo(AstDump.of(first));
    }

    @Nested
    @DisplayName("Oracle")
    class OracleGrammar {

        @Test
        @DisplayName("계층 질의 — START WITH · CONNECT BY PRIOR · NOCYCLE · ORDER SIBLINGS BY")
        void hierarchicalQuery() {
            for (String sql : List.of(
                    "SELECT id FROM emp START WITH mgr IS NULL CONNECT BY PRIOR id = mgr",
                    "SELECT id FROM emp CONNECT BY PRIOR id = mgr START WITH mgr IS NULL",
                    "SELECT id FROM emp CONNECT BY NOCYCLE PRIOR id = mgr",
                    "SELECT id FROM emp CONNECT BY PRIOR id = mgr ORDER SIBLINGS BY nm")) {
                roundTrips(sql, "oracle");
            }
        }

        /**
         * {@code CONNECT_BY_ROOT} 는 이름에 밑줄이 있어 토크나이저 눈에 컬럼 하나로 보였다 —
         * 뒤에 오는 것이 한정된 이름이면({@code CONNECT_BY_ROOT t.c}) 별칭 자리에 점이 와서
         * 파싱이 <b>터졌고</b>, 한정되지 않았으면({@code CONNECT_BY_ROOT c}) 별칭으로
         * <b>조용히</b> 먹혀 그 연산자가 빠진 질의가 나갔다. 그래서 두 모양을 다 든다.
         */
        @Test
        @DisplayName("CONNECT_BY_ROOT — 계층 뿌리 행의 값을 가리킨다")
        void connectByRoot() {
            for (String sql : List.of(
                    "SELECT CONNECT_BY_ROOT nm AS root_nm FROM emp CONNECT BY PRIOR id = mgr",
                    "SELECT CONNECT_BY_ROOT e.nm FROM emp e CONNECT BY NOCYCLE PRIOR e.id = e.mgr")) {
                roundTrips(sql, "oracle");
            }
        }

        @Test
        @DisplayName("LISTAGG … WITHIN GROUP (ORDER BY …) — 집계 인자의 순서를 정하는 절이다")
        void withinGroup() {
            roundTrips("SELECT LISTAGG(nm, ',') WITHIN GROUP (ORDER BY nm) FROM emp", "oracle");
            roundTrips("SELECT PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY amt DESC) FROM t", "oracle");
        }

        @Test
        @DisplayName("FETCH FIRST — PERCENT·WITH TIES 는 행 수를 바꾸므로 버리지 않는다")
        void fetchFirst() {
            for (String sql : List.of(
                    "SELECT a FROM t ORDER BY a FETCH FIRST 10 ROWS ONLY",
                    "SELECT a FROM t ORDER BY a FETCH NEXT 10 ROWS ONLY",
                    "SELECT a FROM t ORDER BY a FETCH FIRST 10 ROWS WITH TIES",
                    "SELECT a FROM t ORDER BY a FETCH FIRST 10 PERCENT ROWS ONLY")) {
                roundTrips(sql, "oracle");
            }
        }

        /**
         * {@code DATE '…'} 는 캐스트가 아니라 문자열→날짜 변환이라 Oracle 이 <b>제 node 로</b> 읽고
         * <b>제 생성기로</b> 되돌린다. 이 왕복이 코드베이스에서 방언별 Generator 오버라이드가 실제로
         * 도는 유일한 자리다 — 여기가 끊기면 기반 생성기가 이 node 의 정규 철자를 몰라 재생성 시점에
         * 터진다(권한 셰이핑이 그 지점을 지난다).
         */
        @Test
        @DisplayName("DATE '…' 는 캐스트가 아니라 제 표기 그대로 돌아온다")
        void dateLiteralKeepsItsOwnForm() {
            String sql = "SELECT DATE '2026-01-01' FROM dual";
            roundTrips(sql, "oracle");

            assertThat(parse(sql, "oracle").sql(Dialect.of("oracle")))
                    .isEqualTo(sql)
                    .doesNotContain("CAST");
        }

        @Test
        @DisplayName("TIMESTAMP 는 캐스트 그대로다 — 방언이 가로채는 것은 DATE 하나다")
        void timestampStaysACast() {
            String sql = "SELECT TIMESTAMP '2026-01-01 00:00:00' FROM dual";
            roundTrips(sql, "oracle");

            assertThat(parse(sql, "oracle").sql(Dialect.of("oracle"))).contains("CAST(");
        }

        @Test
        @DisplayName("PIVOT · UNPIVOT — IN 목록의 값이 곧 출력 컬럼이다")
        void pivot() {
            for (String sql : List.of(
                    "SELECT a FROM t PIVOT(SUM(x) FOR y IN ('z', 'q'))",
                    "SELECT a FROM t UNPIVOT(x FOR y IN (z, q)) AS u",
                    "SELECT a FROM t PIVOT(SUM(x) FOR y IN ('z')) PIVOT(MAX(b) FOR c IN ('d'))",
                    // 출력 컬럼 이름을 별칭으로 정하는 형태 — 실무에서 쓰는 쪽이 이것이다.
                    "SELECT a FROM t PIVOT(SUM(x) FOR y IN ('z' AS zz, 'q' AS qq))",
                    "SELECT a FROM t UNPIVOT(x FOR y IN (z AS 'zz', q AS 'qq'))")) {
                roundTrips(sql, "oracle");
            }
        }

        /**
         * 읽기만 해서는 모자란다 — <b>쓴 자리에 되돌려야</b> 한다. Oracle 은 두 자리를 다 받지만
         * 방언마다 받는 자리가 달라(BigQuery {@code FIRST_VALUE} 는 괄호 안만, Oracle {@code LAG} 는
         * 괄호 밖만) 한 모양으로 접으면 같은 방언 안에서 문법이 깨진 SQL 이 나간다.
         * {@link #roundTrips} 가 절이 재생성에서 사라지는 것도 같이 잡는다 — 그쪽은 문법이 맞고
         * <b>결과 값만</b> 달라지는 실패라 더 조용하다.
         */
        @Test
        @DisplayName("널 처리 절 — IGNORE/RESPECT NULLS 를 괄호 안·밖 쓴 자리에 되돌린다")
        void nullTreatment() {
            for (String sql : List.of(
                    "SELECT LAST_VALUE(x IGNORE NULLS) OVER (PARTITION BY a ORDER BY b) FROM t",
                    "SELECT LAST_VALUE(x) IGNORE NULLS OVER (PARTITION BY a ORDER BY b) FROM t",
                    "SELECT FIRST_VALUE(x RESPECT NULLS) OVER (ORDER BY b) FROM t",
                    "SELECT LAG(x) RESPECT NULLS OVER (ORDER BY b) FROM t",
                    "SELECT NTH_VALUE(x, 2) IGNORE NULLS OVER (ORDER BY b) FROM t")) {
                roundTrips(sql, "oracle");
            }
        }

        /** 이슈 #1401 의 실패 SQL 형태 — 인자가 CASE 식이라 절 앞 토큰이 END 다. */
        @Test
        @DisplayName("CASE 식을 인자로 둔 IGNORE NULLS")
        void nullTreatmentAfterCaseArgument() {
            String sql = "SELECT LAST_VALUE(CASE WHEN a = 1 THEN b END IGNORE NULLS)"
                    + " OVER (PARTITION BY ym ORDER BY sn) AS g FROM t";

            assertThat(parse(sql, "oracle").sql(Dialect.of("oracle"))).contains("END IGNORE NULLS)");
            roundTrips(sql, "oracle");
        }

        /**
         * incident 2026-09-16 — 스키마로 한정한 사용자 함수를 못 읽어 eval 의 gold SQL 이
         * 통째로 거부됐다. 파생 테이블 안에서는 백트래킹이 오류 위치를 첫 select 항목으로
         * 되돌려, 멀쩡한 {@code RANK()} 가 범인으로 지목됐다.
         */
        @Test
        @DisplayName("스키마·패키지로 한정한 함수 호출 — ERPUSER.FN(x)")
        void qualifiedFunctionCall() {
            for (String sql : List.of(
                    "SELECT ERPUSER.DHAFN_DS_CODE('CN', 'K', cd) AS nm FROM t",
                    "SELECT ERPUSER.FN() FROM t",
                    "SELECT ERPUSER.PKG.FN(id) FROM t",
                    "SELECT NVL(nm, ERPUSER.FN(cd)) FROM t",
                    "SELECT ERPUSER.FN(id) OVER (ORDER BY b) FROM t",
                    "SELECT * FROM (SELECT RANK() OVER (ORDER BY b DESC) AS r,"
                        + " ERPUSER.FN('CN', c) AS nm FROM t) WHERE r <= 5")) {
                roundTrips(sql, "oracle");
            }
        }

        /** 한정된 이름은 사용자 함수다 — 내장으로 승격하면 재생성에서 스키마가 사라진다. */
        @Test
        @DisplayName("한정된 이름은 같은 철자의 내장 함수로 승격되지 않는다")
        void qualifiedNameIsNotPromoted() {
            assertThat(parse("SELECT ERPUSER.ROUND(x, 2) FROM t", "oracle").sql(Dialect.of("oracle")))
                    .isEqualTo("SELECT ERPUSER.ROUND(x, 2) FROM t");
            assertThat(parse("SELECT x.EXTRACT(1) FROM t", "oracle").sql(Dialect.of("oracle")))
                    .isEqualTo("SELECT x.EXTRACT(1) FROM t");
        }

        /**
         * 이름을 문자열로만 들면 인용이 딸려오지 않는다. 떨어뜨리면 {@code "My Fn"(x)} 가
         * {@code My Fn(x)} 로 나가 파싱조차 안 되는 SQL 이 된다.
         */
        @Test
        @DisplayName("인용한 함수 이름은 인용을 지키고, 내장으로 접히지 않는다")
        void quotedFunctionNameKeepsItsQuotes() {
            for (String sql : List.of(
                    "SELECT \"My Fn\"(x) FROM t",
                    "SELECT \"ERP\".\"FN\"(x) FROM t",
                    "SELECT ERPUSER.\"My Fn\"(x) FROM t")) {
                roundTrips(sql, "oracle");
            }
            // 내장과 철자가 같아도 인용했으면 사용자 함수다 — 승격하면 인용이 사라지고 대소문자가 접힌다.
            assertThat(parse("SELECT \"count\"(x) FROM t", "oracle").sql(Dialect.of("oracle")))
                    .isEqualTo("SELECT \"count\"(x) FROM t");
        }

        /** {@code b.id(+)} 는 호출과 모양이 겹친다 — 한정 함수로 읽으면 외부조인이 사라진다. */
        @Test
        @DisplayName("외부조인 표시는 한정 함수 호출과 갈린다")
        void joinMarkIsNotAFunctionCall() {
            roundTrips("SELECT a.id FROM a, b WHERE a.id = b.id(+) AND ERPUSER.FN(a.id) = 'Y'", "oracle");
        }
    }

    @Nested
    @DisplayName("PostgreSQL")
    class PostgresGrammar {

        @Test
        @DisplayName("FILTER (WHERE …) — 그 집계 하나에만 걸린다")
        void aggregateFilter() {
            roundTrips("SELECT SUM(x) FILTER (WHERE x > 1) FROM t", "postgres");
            roundTrips("SELECT SUM(x) FILTER (WHERE x > 1) OVER (ORDER BY y) FROM t", "postgres");
        }

        @Test
        @DisplayName("그 조건은 질의의 WHERE 가 아니다")
        void filterIsNotTheQueryPredicate() {
            Expression tree = parse("SELECT SUM(x) FILTER (WHERE x > 1) FROM t", "postgres");

            assertThat(tree.node("where")).isNull();
        }

        @Test
        @DisplayName("배열 첨자 · 테이블 함수 · LATERAL · WITH ORDINALITY")
        void arraysAndSetReturningFunctions() {
            for (String sql : List.of(
                    "SELECT a[1], m['k'] FROM t",
                    "SELECT * FROM pg_catalog.generate_series(1, 10)",
                    "SELECT * FROM t, LATERAL (SELECT 1 AS x) AS d",
                    "SELECT * FROM UNNEST(xs) WITH ORDINALITY AS u(v, n)")) {
                roundTrips(sql, "postgres");
            }
        }

        @Test
        @DisplayName("VALUES 는 SELECT 없이도 질의다")
        void valuesIsAQuery() {
            roundTrips("VALUES (1, 'a'), (2, 'b')", "postgres");
            roundTrips("SELECT a FROM (VALUES (1), (2)) AS t(a)", "postgres");
            roundTrips("WITH RECURSIVE r(n) AS (VALUES (1) UNION ALL SELECT n + 1 FROM r) "
                    + "SELECT n FROM r", "postgres");
        }

        @Test
        @DisplayName("GROUPING SETS — 빈 괄호는 전체 합계라 버리면 안 된다")
        void groupingSets() {
            for (String sql : List.of(
                    "SELECT a FROM t GROUP BY GROUPING SETS ((x, y), ())",
                    "SELECT a FROM t GROUP BY GROUPING SETS (x, ())")) {
                roundTrips(sql, "postgres");
            }
        }

        @Test
        @DisplayName("블록 주석은 겹칠 수 있다 — 깊이를 안 세면 주석 본문을 SQL 로 읽는다")
        void nestedBlockComments() {
            assertThatCode(() -> parse("SELECT c /* c1 /* c2 */ c3 */ FROM t", "postgres"))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("어느 방언에서나")
    class Common {

        @Test
        @DisplayName("COUNT(DISTINCT a, b) 는 (a, b) 짝의 가짓수다 — 인자 하나만 감싸면 뜻이 달라진다")
        void distinctWrapsEveryArgument() {
            Expression tree = parse("SELECT COUNT(DISTINCT a, b) FROM t", "postgres");

            assertThat(tree.sql(Dialect.of("postgres"))).contains("DISTINCT a, b");
        }

        @Test
        @DisplayName("프레임 경계에 방향이 없어도 된다 — 없는 것과 틀린 것은 다르다")
        void frameBoundWithoutDirection() {
            roundTrips("SELECT SUM(x) OVER (PARTITION BY a RANGE BETWEEN 1 AND 3) FROM t", "postgres");
        }

        /**
         * 파서는 관대하고 판정은 DB 가 한다 — 상류 골든도 postgres 덤프로 이 구문을 읽는다
         * ({@code sqlast/golden/identity.postgres.jsonl:367}).
         */
        @Test
        @DisplayName("널 처리 절에 방언 게이팅이 없다")
        void nullTreatmentIsNotDialectGated() {
            roundTrips("SELECT LAST_VALUE(x) IGNORE NULLS OVER (ORDER BY b) FROM t", "postgres");
            roundTrips("SELECT LAST_VALUE(x IGNORE NULLS) OVER (ORDER BY b) FROM t", "bigquery");
        }

        /**
         * {@code IGNORE}·{@code RESPECT} 는 mysql 을 빼면 예약어가 아니다. 한 토큰만 보고 먹으면
         * 이 별칭이 절로 읽혀 조용히 사라진다.
         */
        @Test
        @DisplayName("`f(x) ignore` 는 여전히 별칭이다 — 두 토큰을 함께 봐야 하는 이유")
        void loneIgnoreStaysAnAlias() {
            Select select = (Select) parse("SELECT MAX(x) ignore FROM t", "postgres");
            Expression projection = select.projections().get(0);

            assertThat(projection).isInstanceOf(Alias.class);
            assertThat(((Identifier) projection.node("alias")).name()).isEqualTo("ignore");
        }

        @Test
        @DisplayName("예약어가 이름으로 쓰인 자리 — `all`·`interval`")
        void reservedWordsUsedAsNames() {
            roundTrips("WITH all AS (SELECT 1 AS c) SELECT all.c FROM all", "postgres");
            roundTrips("SELECT * FROM t WHERE interval IS NULL", "postgres");
        }

        /**
         * ⚠️ IS 의 우변으로 읽으면 {@code DISTINCT} 에서 멎고 남은 {@code FROM} 이 절 경계로
         * 읽혀 문장이 거기서 끊긴다. 방언과 무관했다 — 편집기의 문법 게이트도 nl2sql 의
         * compile check 도 같은 파서를 타서 정상 질의가 통째로 거절됐다. 그때 나가던 메시지는
         * {@link HaltDiagnostics} 가 따로 잠근다.
         */
        @Test
        @DisplayName("IS [NOT] DISTINCT FROM 은 IS 의 우변이 아니라 제 연산자다")
        void nullSafeComparison() {
            for (String dialect : List.of("postgres", "oracle", "tsql", "mysql", "duckdb", "bigquery")) {
                roundTrips("SELECT a FROM t WHERE a IS DISTINCT FROM b", dialect);
                roundTrips("SELECT a FROM t WHERE a IS NOT DISTINCT FROM b", dialect);
                // 우변이 NULL 리터럴인 형태 — IS 의 우변을 읽던 경로와 겹치는 자리다.
                roundTrips("SELECT a FROM t WHERE a IS DISTINCT FROM NULL", dialect);

                assertThat(parse("SELECT a FROM t WHERE a IS NOT DISTINCT FROM b", dialect)
                        .sql(Dialect.of(dialect)))
                        .as(dialect)
                        .isEqualTo("SELECT a FROM t WHERE a IS NOT DISTINCT FROM b");
            }
        }

        /**
         * ⚠️ FROM 을 선택적으로 읽으면 DISTINCT 가 IS 의 우변으로 먹혀 <b>원문과 다른 질의</b>가
         * 조용히 나간다. 못 읽는 것과 다르게 읽는 것은 다르다 — 여기서 멈추는 쪽을 잠근다.
         */
        @Test
        @DisplayName("IS DISTINCT 뒤에 FROM 이 없으면 멈춘다 — DISTINCT 를 우변으로 삼키지 않는다")
        void isDistinctWithoutFromStops() {
            assertThatThrownBy(() -> parse("SELECT a FROM t WHERE a IS DISTINCT b", "postgres"))
                    .isInstanceOf(ParseException.class);
        }

        /**
         * 2026-09-07 후보 코퍼스 측정에서 드러났다 — 어느 방언에서도 {@code ESCAPE} 가 안 읽혔다.
         * 버리면 {@code \_} 가 "밑줄 한 글자" 에서 "임의 한 글자" 로 바뀐다.
         */
        // bigquery 는 빠진다 — GoogleSQL 의 LIKE 에는 ESCAPE 절이 없고 패턴 안의 역슬래시가 이스케이프다.
        @Test
        @DisplayName("LIKE … ESCAPE — 이스케이프 문자는 값이다")
        void likeEscape() {
            for (String dialect : List.of("postgres", "oracle", "tsql", "mysql", "sybase", "db2")) {
                roundTrips("SELECT a FROM t WHERE nm LIKE 'a!_%' ESCAPE '!'", dialect);
                roundTrips("SELECT a FROM t WHERE nm NOT LIKE 'a!%%' ESCAPE '!'", dialect);
            }
            roundTrips("SELECT a FROM t WHERE nm ILIKE 'a!%%' ESCAPE '!'", "postgres");
            assertThat(parse("SELECT a FROM t WHERE nm LIKE 'a!%%' ESCAPE '!'", "postgres").sql(Dialect.of("postgres")))
                    .isEqualTo("SELECT a FROM t WHERE nm LIKE 'a!%%' ESCAPE '!'");
        }

        @Test
        @DisplayName("IN 의 괄호 — 값 목록과 질의를 짝 괄호 뒤가 가른다")
        void inListVersusQuery() {
            roundTrips("SELECT a FROM t WHERE a IN ((SELECT 1), 2)", "postgres");
            roundTrips("SELECT a FROM t WHERE a IN ((SELECT 1) EXCEPT (SELECT 2))", "postgres");
        }

        @Test
        @DisplayName("방언이 가로채지 않으면 타입 접두 리터럴은 캐스트로 접힌다")
        void typedLiteralFoldsToACastByDefault() {
            String sql = "SELECT DATE '2026-01-01' FROM t";
            roundTrips(sql, "postgres");

            assertThat(parse(sql, "postgres").sql(Dialect.of("postgres")))
                    .isEqualTo("SELECT CAST('2026-01-01' AS DATE) FROM t");
        }

        /**
         * ⚠️ 인용 문자가 값 안에 있으면 겹쳐서 벗어난다 — 안 그러면 인용이 그 자리에서 끝나
         * 문법이 깨진 SQL 이 나간다. 대괄호 쪽은 {@code TSqlGrammar.bracketEscape} 가 잠근다.
         */
        @Test
        @DisplayName("백틱이 든 이름은 백틱을 겹쳐 벗어난다 — mysql·databricks")
        void backtickInsideAnIdentifierIsEscaped() {
            String sql = "SELECT `a``b` FROM t";

            for (String dialect : List.of("mysql", "databricks")) {
                roundTrips(sql, dialect);
                assertThat(parse(sql, dialect).findAll(Identifier.class))
                        .as(dialect).extracting(Identifier::name).contains("a`b");
                assertThat(parse(sql, dialect).sql(Dialect.of(dialect)))
                        .as(dialect).contains("`a``b`");
            }
        }
    }

    /**
     * Purpose: incident — 2026-09-03. {@code IS DISTINCT FROM} 을 못 읽어 남은 {@code FROM} 이
     * "문장이 끝나지 않았다" 로 나갔다. 그 말은 <b>원문이 잘못됐다</b>는 뜻이라 고객은 제 SQL 을
     * 고치려 들었고, 파서가 멎었다는 신호는 아무 데도 남지 않았다.
     *
     * <p>여기서 잠그는 것은 문법이 아니라 <b>메시지가 원인을 짚는가</b>이다. 이식 범위 밖 구문이
     * 나오는 것은 앞으로도 정상이지만, 그때마다 원인을 못 짚는 것은 정상이 아니다.
     */
    @Nested
    @DisplayName("멎은 자리 — 메시지가 원인을 짚는다")
    class HaltDiagnostics {

        /**
         * ⚠️ 여기 쓰는 꼬리는 <b>문법이 될 수 없는 것</b>이라야 한다. 아직 못 읽는 구문을 쓰면
         * 그 구문이 이식되는 날 이 테스트가 조용히 무의미해진다 — 실제로 {@code FOR UPDATE} 로
         * 썼다가 잠금 절이 이식되면서 갈렸다.
         */
        @Test
        @DisplayName("문장이 안 끝났다고 말하지 않는다 — 거기서부터 못 읽었다고 말한다")
        void unreadTailSaysSo() {
            assertThatThrownBy(() -> parse("SELECT a FROM t)", "postgres"))
                    .isInstanceOf(ParseException.class)
                    .hasMessageContaining(")")
                    .hasMessageContaining("읽지 못했다");
        }

        @Test
        @DisplayName("세미콜론이 빠진 것은 그렇게 말한다 — 미이식 구문과 섞지 않는다")
        void missingSemicolonIsItsOwnCase() {
            assertThatThrownBy(() -> parse("SELECT 1 SELECT 2", "postgres"))
                    .isInstanceOf(ParseException.class)
                    .hasMessageContaining("세미콜론");
        }

        /**
         * ⚠️ 인자 구분자가 키워드인 함수 형태({@code TRIM(BOTH … FROM …)})는 아직 이식되지
         * 않았다. 함수 이름을 안 실으면 "닫는 괄호가 없다" 로만 나가, 어느 함수의 어느 형태가
         * 안 읽혔는지 알 수 없다 — 이식 요청으로 이어지지 않는 신호다.
         */
        @Test
        @DisplayName("함수 인자에서 멎으면 어느 함수인지 밝힌다")
        void functionArgumentHaltNamesTheFunction() {
            assertThatThrownBy(() -> parse("SELECT TRIM(BOTH ' ' FROM c) FROM t", "postgres"))
                    .isInstanceOf(ParseException.class)
                    .hasMessageContaining("TRIM");
        }

        @Test
        @DisplayName("SQL 이 중간에 끝나면 빈 따옴표를 보이지 않고 끝났다고 말한다")
        void truncatedSqlSaysItEnded() {
            haltsWith("SELECT a FROM t WHERE", "식이 올 자리에서 SQL 이 끝났다 (line 1, col 22)");
            haltsWith("SELECT a FROM", "식별자가 올 자리에서 SQL 이 끝났다 (line 1, col 14)");
            haltsWith("SELECT CAST(a", "AS 가 올 자리에서 SQL 이 끝났다 (line 1, col 14)");
            haltsWith("SELECT a FROM t WHERE b IN (1, 2", "IN 닫는 괄호가 없다 - SQL 이 여기서 끝났다 (line 1, col 33)");
            haltsWith("SELECT SUM(a", "SUM(…) 의 인자를 읽지 못했다 - SQL 이 여기서 끝났다 (line 1, col 13)");
            // 중간의 틀린 글자는 그대로 인용한다.
            haltsWith("SELECT a FROM t WHERE b = )", "식이 올 자리에 ')' (line 1, col 27)");
        }

        @Test
        @DisplayName("빠진 부호의 이름에 조사를 붙여 쓴다")
        void missingTokenIsNamedWithItsParticle() {
            haltsWith("SELECT a FROM (SELECT b FROM u", "테이블 소스 닫는 괄호가 없다 - 'FROM' (line 1, col 25)");
            haltsWith("SELECT {'a' 1}", "struct 리터럴의 콜론 기호가 없다 - '1' (line 1, col 13)");
        }

        private void haltsWith(String sql, String message) {
            assertThatThrownBy(() -> parse(sql, "postgres"))
                    .as(sql)
                    .isInstanceOf(ParseException.class)
                    .hasMessage(message);
        }
    }

    @Nested
    @DisplayName("Microsoft SQL Server")
    class TSqlGrammar {

        /**
         * ⚠️ 재생성이 <b>어떤 인용 부호</b>를 쓰는지는 여기서 정하지 않는다 — 그건
         * {@link IdentifierQuoting} 소관이다. 여기가 잠그는 것은 대괄호가 <b>읽히고</b>, 되돌린
         * 뒤에도 같은 방언이 <b>같은 인용 식별자로 다시 읽는다</b> 는 것이다. 인용이 통째로
         * 벗겨지면 {@code order date} 가 두 토큰이 되어 문장이 깨진다.
         */
        @Test
        @DisplayName("대괄호 식별자가 읽히고, 되돌린 뒤에도 같은 인용 식별자로 다시 읽힌다")
        void bracketIdentifiers() {
            roundTrips("SELECT [order date] FROM [dbo].[my table]", "tsql");

            Expression select = parse("SELECT [order date] FROM t", "tsql");
            assertThat(select.findAll(Identifier.class))
                    .extracting(Identifier::name, Identifier::quoted)
                    .contains(Tuple.tuple("order date", true));

            String regenerated = select.sql(Dialect.of("tsql"));
            assertThat(parse(regenerated, "tsql").findAll(Identifier.class))
                    .as("%s — 인용이 벗겨지면 이름 하나가 두 토큰이 된다", regenerated)
                    .extracting(Identifier::name, Identifier::quoted)
                    .contains(Tuple.tuple("order date", true));
        }

        @Test
        @DisplayName("닫는 대괄호는 겹쳐서 이스케이프한다")
        void bracketEscape() {
            roundTrips("SELECT [a]]b] FROM t", "tsql");

            assertThat(parse("SELECT [a]]b] FROM t", "tsql").findAll(Identifier.class))
                    .extracting(Identifier::name).contains("a]b");
        }

        /**
         * 괄호 친 {@code TOP (10)} 이 특히 위험했다 — 함수 호출로 읽히면 뒤따르는 projection 이
         * 그 별칭으로 밀려, 에러 없이 <b>행 제한만</b> 사라진다. 그래서 두 모양을 다 든다.
         * {@code PERCENT}·{@code WITH TIES} 는 행 수를 바꾸므로 장식이 아니다.
         */
        @Test
        @DisplayName("TOP n — projection 앞에 오는 행 제한이다")
        void top() {
            for (String sql : List.of(
                    "SELECT TOP 10 a FROM t",
                    "SELECT TOP (10) a FROM t",
                    "SELECT DISTINCT TOP 5 a FROM t",
                    "SELECT TOP 10 PERCENT a FROM t ORDER BY a",
                    "SELECT TOP 10 WITH TIES a FROM t ORDER BY a")) {
                roundTrips(sql, "tsql");
            }

            Expression select = parse("SELECT TOP (10) a FROM t", "tsql");
            assertThat(select.list("expressions"))
                    .as("행 제한이 projection 으로 새면 TOP 이 사라진 질의가 된다")
                    .hasSize(1);
            assertThat(select.node("top")).isNotNull();
        }

        @Test
        @DisplayName("TOP n * — 별표는 곱셈이 아니라 projection 이고, FROM 의 테이블이 남는다")
        void topBeforeStar() {
            for (String sql : List.of("SELECT TOP 10 * FROM t", "SELECT TOP (10) * FROM t")) {
                roundTrips(sql, "tsql");
                assertThat(parse(sql, "tsql").findAll(Table.class)).as(sql).extracting(Table::name).containsExactly("t");
            }
            assertThat(parse("SELECT TOP 10 START AT 11 * FROM t", "sap_iq").findAll(Table.class))
                    .extracting(Table::name).containsExactly("t");
        }

        @Test
        @DisplayName("WITH 없는 테이블 힌트 — 함수 호출이나 별칭의 컬럼 목록이 아니다")
        void tableHintsWithoutWith() {
            for (String sql : List.of(
                    "SELECT id FROM dbo.emp (NOLOCK)",
                    "SELECT id FROM dbo.emp (NOLOCK) e",
                    "SELECT id FROM dbo.emp e (NOLOCK)")) {
                roundTrips(sql, "tsql");

                Table table = parse(sql, "tsql").find(Table.class).orElseThrow();
                assertThat(table.name()).as(sql).isEqualTo("emp");
                assertThat(table.list("hints")).as(sql).hasSize(1);
            }
            assertThat(parse("SELECT id FROM emp e (NOLOCK)", "tsql").sql(Dialect.of("tsql")))
                    .isEqualTo(parse("SELECT id FROM emp e WITH (NOLOCK)", "tsql").sql(Dialect.of("tsql")));

            roundTrips("SELECT a FROM dbo.fn(1) f (a, b)", "tsql");
        }
    }

    /**
     * 2026-08-25 실측에서 {@code tsql} 근사가 3계층 전부에서 깨졌던 방언이다 — 파싱 실패(`*=`·
     * {@code AT ISOLATION}·{@code COMPUTE}·{@code PLAN}), 조용한 오파싱({@code HOLDLOCK} 이 별칭),
     * 재생성 비호환({@code "id"} 가 {@code [id]}). 여기 줄들은 그 목록에서 왔고, 고객 운영 SQL 이
     * 오면 그 위에 더해진다.
     */
    @Nested
    @DisplayName("Sybase ASE")
    class SybaseGrammar {

        @Test
        @DisplayName("*= · =* 외부조인 — 곱셈과 비교로 갈라 읽으면 `=` 가 식 자리에 남는다")
        void legacyOuterJoinOperators() {
            for (String sql : List.of(
                    "SELECT a.id, b.nm FROM a, b WHERE a.id *= b.id",
                    "SELECT a.id, b.nm FROM a, b WHERE a.id =* b.id",
                    "SELECT a.id FROM a, b WHERE a.id *= b.id AND b.st = 'A'")) {
                roundTrips(sql, "sybase");
            }
            assertThat(parse("SELECT a.id FROM a, b WHERE a.id =* b.id", "sybase").sql(Dialect.of("sybase")))
                    .as("`=*` 를 `=` 와 별표로 가르면 우변이 `*` 가 되고 b.id 는 별칭이 된다")
                    .contains("a.id =* b.id");
            assertThat(parse("SELECT a * 2 FROM t", "sybase").sql(Dialect.of("sybase")))
                    .as("띄어 쓴 별표는 여전히 곱셈이다")
                    .isEqualTo("SELECT a * 2 FROM t");
        }

        /**
         * ⚠️ 이것이 실측의 "조용한 오파싱" 이다 — {@code FROM emp HOLDLOCK} 이 {@code FROM emp AS HOLDLOCK}
         * 으로 읽혀 잠금 지시만 사라진 채 실행됐다. 에러가 없어 아무도 몰랐다.
         */
        @Test
        @DisplayName("HOLDLOCK 은 별칭이 아니라 잠금 힌트다")
        void bareTableHints() {
            for (String sql : List.of(
                    "SELECT id FROM emp HOLDLOCK",
                    "SELECT id FROM emp e HOLDLOCK",
                    "SELECT id FROM emp NOHOLDLOCK",
                    "SELECT id FROM emp READPAST",
                    "SELECT id FROM emp SHARED",
                    "SELECT id FROM emp PARALLEL 2",
                    "SELECT id FROM emp e (INDEX idx_emp_id PREFETCH 16 LRU) HOLDLOCK WHERE id > 1")) {
                roundTrips(sql, "sybase");
            }

            Table table = parse("SELECT id FROM emp HOLDLOCK", "sybase").find(Table.class).orElseThrow();
            assertThat(table.aliasName()).as("잠금 지시가 별칭으로 먹혔다").isNull();
            assertThat(table.list("hints")).hasSize(1);
        }

        @Test
        @DisplayName("테이블 뒤 괄호는 인덱스 힌트다 — 다른 방언에서는 테이블 함수 호출")
        void parenIndexHint() {
            for (String sql : List.of(
                    "SELECT id FROM emp (INDEX idx_emp_id)",
                    "SELECT id FROM emp (idx_emp_id)",
                    "SELECT id FROM emp e (INDEX idx_emp_id MRU)")) {
                roundTrips(sql, "sybase");
            }

            Table table = parse("SELECT id FROM emp (INDEX idx_emp_id)", "sybase").find(Table.class).orElseThrow();
            assertThat(table.name()).as("괄호를 호출로 읽으면 테이블이 함수가 된다").isEqualTo("emp");
            assertThat(table.list("hints")).hasSize(1);
            // 파생 테이블의 괄호는 여전히 별칭의 컬럼 목록이다.
            roundTrips("SELECT a FROM (SELECT 1 AS x) d (a)", "sybase");
        }

        @Test
        @DisplayName("문장 꼬리 — COMPUTE · FOR READ ONLY · FOR UPDATE OF · AT ISOLATION · FOR BROWSE · PLAN")
        void statementTail() {
            for (String sql : List.of(
                    "SELECT dept, sal FROM emp ORDER BY dept COMPUTE SUM(sal) BY dept",
                    "SELECT dept, sal FROM emp ORDER BY dept COMPUTE SUM(sal), AVG(sal)",
                    "SELECT dept, sal FROM emp ORDER BY dept COMPUTE SUM(sal) BY dept COMPUTE SUM(sal)",
                    "SELECT id FROM emp FOR READ ONLY",
                    "SELECT id FROM emp FOR UPDATE OF nm, sal",
                    "SELECT id FROM emp AT ISOLATION READ UNCOMMITTED",
                    "SELECT id FROM emp AT ISOLATION REPEATABLE READ",
                    "SELECT id FROM emp AT ISOLATION SERIALIZABLE",
                    "SELECT id FROM emp AT ISOLATION 0",
                    "SELECT id FROM emp FOR BROWSE",
                    "SELECT id FROM emp HOLDLOCK WHERE id > 1 FOR READ ONLY AT ISOLATION 1 FOR BROWSE",
                    "SELECT id FROM emp ORDER BY id PLAN '(i_scan idx_emp_id emp)'",
                    "SELECT id FROM emp PLAN \"(t_scan emp)\"")) {
                roundTrips(sql, "sybase");
            }

            assertThat(parse("SELECT id FROM emp FOR READ ONLY AT ISOLATION READ UNCOMMITTED", "sybase")
                    .sql(Dialect.of("sybase")))
                    .isEqualTo("SELECT id FROM emp FOR READ ONLY AT ISOLATION READ UNCOMMITTED");
        }

        @Test
        @DisplayName("큰따옴표는 식별자가 아니라 문자열이다 — quoted_identifier 기본값(off)")
        void doubleQuoteIsAString() {
            Select select = (Select) parse("SELECT \"a\" FROM t", "sybase");

            assertThat(select.projections().get(0))
                    .isInstanceOfSatisfying(Literal.class,
                            literal -> assertThat(literal.isString()).isTrue());
            // 별칭 자리만은 이름이다 — 되돌릴 때도 같은 글자로 나가야 다시 같은 뜻이 된다.
            roundTrips("SELECT emp_name AS \"Name\" FROM emp", "sybase");
        }

        @Test
        @DisplayName("SELECT nm = emp_name 은 비교가 아니라 별칭 지정이다")
        void assignmentAlias() {
            Select select = (Select) parse("SELECT nm = emp_name, sal FROM emp", "sybase");

            assertThat(select.projections().get(0)).isInstanceOf(Alias.class);
            assertThat(select.sql(Dialect.of("sybase"))).isEqualTo("SELECT emp_name AS nm, sal FROM emp");
            roundTrips("SELECT nm = emp_name, sal FROM emp", "sybase");
            assertThat(parse("SELECT t.a = b FROM t", "sybase").sql(Dialect.of("sybase")))
                    .as("한정된 좌변은 별칭이 될 수 없다")
                    .isEqualTo("SELECT t.a = b FROM t");
        }

        /** 실측의 "재생성 비호환" — tsql 로 읽으면 {@code "id"} 가 {@code [id]} 로 나가 ASE 에서 안 돈다. */
        @Test
        @DisplayName("대괄호 식별자는 없다")
        void noBracketIdentifiers() {
            assertThatThrownBy(() -> parse("SELECT [order date] FROM t", "sybase"))
                    .isInstanceOf(ParseException.class);
        }

        @Test
        @DisplayName("tsql 과 공유하는 표면 — TOP · GETDATE · CONVERT · DATEADD · @@spid · #tmp")
        void sharedTsqlSurface() {
            for (String sql : List.of(
                    "SELECT TOP 10 id FROM t",
                    "SELECT GETDATE(), ISNULL(a, 0) FROM t",
                    "SELECT CONVERT(VARCHAR(10), dt, 112) FROM t",
                    "SELECT DATEADD(dd, 1, dt), DATEDIFF(mm, a, b) FROM t",
                    "SELECT @@spid, a + 'x' FROM #tmp")) {
                roundTrips(sql, "sybase");
            }
        }
    }

    /**
     * 같은 jConnect 로 붙는 ASE 와 <b>같은 글자를 반대로 읽는</b> 자리를 잠근다 — 둘을 한 방언으로
     * 합치면 이 중 한쪽이 에러 없이 틀린다.
     */
    @Nested
    @DisplayName("SAP IQ")
    class SapIqGrammar {

        @Test
        @DisplayName("큰따옴표는 문자열이 아니라 식별자다 — ASE 방언으로 읽으면 WHERE 가 상수 비교가 된다")
        void doubleQuoteIsAnIdentifier() {
            Select select = (Select) parse("SELECT \"a\" FROM t", "sap_iq");

            assertThat(select.findAll(Identifier.class))
                    .extracting(Identifier::name, Identifier::quoted)
                    .contains(Tuple.tuple("a", true));
            assertThat(select.findAll(Literal.class)).isEmpty();
            roundTrips("SELECT \"Emp Name\" FROM dba.\"emp\" WHERE \"st\" = 'A'", "sap_iq");
        }

        @Test
        @DisplayName("대괄호도 식별자다 — 다시 쓸 때는 큰따옴표로 나간다")
        void bracketIsAnIdentifier() {
            assertThat(parse("SELECT [order date] FROM [emp]", "sap_iq").sql(Dialect.of("sap_iq")))
                    .isEqualTo("SELECT \"order date\" FROM \"emp\"");
        }

        @Test
        @DisplayName("TOP n START AT m — START 가 projection 으로, AT 이 별칭으로 새지 않는다")
        void topStartAt() {
            Select select = (Select) parse("SELECT TOP 10 START AT 11 id FROM t ORDER BY id", "sap_iq");

            assertThat(select.projections()).hasSize(1);
            assertThat(select.node("top").node("start")).isNotNull();
            assertThat(select.sql(Dialect.of("sap_iq"))).isEqualTo("SELECT TOP 10 START AT 11 id FROM t ORDER BY id");
            roundTrips("SELECT DISTINCT TOP 5 START AT 6 dept FROM emp ORDER BY dept", "sap_iq");
            assertThat(parse("SELECT TOP 10 start FROM t", "tsql").sql(Dialect.of("tsql")))
                    .as("START 를 예약하지 않은 방언에서는 여전히 컬럼이다")
                    .isEqualTo("SELECT TOP 10 start FROM t");
        }

        @Test
        @DisplayName("CURRENT DATE 는 컬럼에 별칭이 붙은 것이 아니라 상수 하나다")
        void spacedSpecialRegisters() {
            Select select = (Select) parse("SELECT CURRENT DATE, CURRENT TIMESTAMP FROM dummy", "sap_iq");

            assertThat(select.projections()).noneMatch(Alias.class::isInstance);
            roundTrips("SELECT CURRENT DATE, CURRENT TIMESTAMP FROM dummy", "sap_iq");
        }

        @Test
        @DisplayName("/*+ 로 시작했지만 SQL 토큰으로 안 읽히는 글은 문장을 실패시키지 않고 원문 그대로 남는다")
        void unreadableHintBodyStaysRaw() {
            String sql = "SELECT /*+ 급여 계좌 수 — [[T_ACCT.ACCT_NO]] 기준 */ COUNT(T_ACCT.ACCT_NO) FROM T_ACCT";

            Select select = (Select) parse(sql, "sap_iq");

            assertThat(select.projections()).hasSize(1);
            assertThat(select.sql(Dialect.of("sap_iq")))
                    .startsWith("SELECT /*+ 급여 계좌 수 — [[T_ACCT.ACCT_NO]] 기준 */ COUNT(");
        }

        @Test
        @DisplayName("ASE 고유 문법은 열지 않는다 — `*=` 외부조인·괄호 없는 잠금 힌트")
        void aseOnlyGrammarStaysClosed() {
            assertThatThrownBy(() -> parse("SELECT a.id FROM a, b WHERE a.id *= b.id", "sap_iq"))
                    .isInstanceOf(ParseException.class);
            Table table = parse("SELECT id FROM emp holdlock", "sap_iq").find(Table.class).orElseThrow();
            assertThat(table.aliasName()).as("ASE 의 잠금 지시는 여기서 평범한 별칭이다").isEqualTo("holdlock");
        }
    }

    /**
     * {@code postgres} 근사 시절의 오파싱이 여기 기준이다 — {@code CURRENT DATE} 가 "컬럼 + 별칭" 으로
     * 읽혔고 에러가 없었다. 파싱 실패였던 것({@code WITH UR}·{@code OPTIMIZE FOR}·{@code FOR READ
     * ONLY})도 같이 잠근다.
     */
    @Nested
    @DisplayName("IBM Db2")
    class Db2Grammar {

        @Test
        @DisplayName("CURRENT DATE 는 컬럼에 별칭이 붙은 것이 아니라 상수 하나다")
        void spacedSpecialRegisters() {
            for (String sql : List.of(
                    "SELECT CURRENT DATE FROM SYSIBM.SYSDUMMY1",
                    "SELECT CURRENT TIMESTAMP, CURRENT TIME, CURRENT USER FROM SYSIBM.SYSDUMMY1",
                    "SELECT CURRENT SCHEMA, CURRENT SERVER FROM SYSIBM.SYSDUMMY1",
                    "SELECT CURRENT TIMESTAMP - CURRENT TIMEZONE FROM SYSIBM.SYSDUMMY1")) {
                roundTrips(sql, "db2");
            }

            Select select = (Select) parse("SELECT CURRENT DATE FROM SYSIBM.SYSDUMMY1", "db2");
            assertThat(select.projections().get(0))
                    .as("별칭으로 읽히면 Alias 가 나온다")
                    .isNotInstanceOf(Alias.class);
            assertThat(select.sql(Dialect.of("db2"))).isEqualTo("SELECT CURRENT DATE FROM SYSIBM.SYSDUMMY1");
            assertThat(parse("SELECT current FROM t", "db2").sql(Dialect.of("db2")))
                    .as("뒤에 register 이름이 없으면 평범한 컬럼이다")
                    .isEqualTo("SELECT current FROM t");
        }

        @Test
        @DisplayName("labeled duration — `1 DAY` 는 별칭이 아니라 기간이다")
        void labeledDurations() {
            for (String sql : List.of(
                    "SELECT CURRENT DATE - 1 DAY, CURRENT DATE + 3 MONTHS FROM SYSIBM.SYSDUMMY1",
                    "SELECT dt + 1 YEAR - 2 HOURS FROM t",
                    "SELECT id FROM t WHERE dt BETWEEN CURRENT DATE - 7 DAYS AND CURRENT DATE")) {
                roundTrips(sql, "db2");
            }

            assertThat(parse("SELECT CURRENT DATE - 1 DAY FROM SYSIBM.SYSDUMMY1", "db2").sql(Dialect.of("db2")))
                    .isEqualTo("SELECT CURRENT DATE - 1 DAY FROM SYSIBM.SYSDUMMY1");
            assertThat(parse("SELECT amt day FROM t", "db2").sql(Dialect.of("db2")))
                    .as("산술의 우변이 아니면 여전히 별칭이다")
                    .isEqualTo("SELECT amt AS day FROM t");
        }

        @Test
        @DisplayName("문장 꼬리 — WITH UR · FOR READ ONLY · FOR FETCH ONLY · OPTIMIZE FOR n ROWS, 순서 자유")
        void statementTail() {
            for (String sql : List.of(
                    "SELECT id FROM t WITH UR",
                    "SELECT id FROM t WITH CS",
                    "SELECT id FROM t FOR READ ONLY",
                    "SELECT id FROM t FOR FETCH ONLY",
                    "SELECT id FROM t FOR READ ONLY WITH UR",
                    "SELECT id FROM t OPTIMIZE FOR 10 ROWS",
                    "SELECT id FROM t OPTIMIZE FOR 1 ROW WITH RR",
                    "SELECT id FROM t ORDER BY id FETCH FIRST 10 ROWS ONLY WITH UR",
                    "SELECT id FROM t WITH UR OPTIMIZE FOR 5 ROWS FOR READ ONLY",
                    "SELECT id FROM t FOR UPDATE OF nm")) {
                roundTrips(sql, "db2");
            }

            assertThat(parse("SELECT id FROM t WITH UR OPTIMIZE FOR 5 ROWS FOR READ ONLY", "db2").sql(Dialect.of("db2")))
                    .as("어느 순서로 읽어도 한 순서로 낸다")
                    .isEqualTo("SELECT id FROM t FOR READ ONLY OPTIMIZE FOR 5 ROWS WITH UR");
        }

        @Test
        @DisplayName("VALUES 는 괄호 없는 한 칸짜리 행도 받는다 — SYSDUMMY1 없이 상수를 묻는 관용구")
        void bareValues() {
            roundTrips("VALUES 1", "db2");
            roundTrips("VALUES CURRENT DATE", "db2");
            roundTrips("VALUES (1, 'a'), (2, 'b')", "db2");
            assertThat(parse("VALUES 1", "db2")).isEqualTo(parse("VALUES (1)", "db2"));
        }

        @Test
        @DisplayName("공통 표면 — FETCH FIRST · 윈도우 · 인용 식별자 · Db2 함수")
        void sharedSurface() {
            for (String sql : List.of(
                    "SELECT id FROM t FETCH FIRST 1 ROW ONLY",
                    "SELECT ROW_NUMBER() OVER (ORDER BY id) AS rn FROM t",
                    "SELECT \"MixedCase\" FROM t",
                    "SELECT DAYS(dt), MONTHS_BETWEEN(a, b), TIMESTAMPDIFF(16, CHAR(a - b)) FROM t",
                    "SELECT CAST(a AS DECFLOAT), CAST(b AS VARGRAPHIC(10)) FROM t")) {
                roundTrips(sql, "db2");
            }
        }
    }

    @Nested
    @DisplayName("MySQL")
    class MySqlGrammar {

        @Test
        @DisplayName("백틱 식별자가 읽히고 재생성물에도 백틱으로 남는다")
        void backtickIdentifiers() {
            roundTrips("SELECT `order date` FROM `my table`", "mysql");

            assertThat(parse("SELECT `order date` FROM t", "mysql").sql(Dialect.of("mysql")))
                    .as("큰따옴표로 되돌리면 이 자리가 식별자가 아니라 문자열이 된다")
                    .contains("`order date`");
        }

        @Test
        @DisplayName("큰따옴표는 식별자가 아니라 문자열이다 — 기본 설정의 MySQL")
        void doubleQuoteIsAString() {
            Select select = (Select) parse("SELECT \"a\" FROM t", "mysql");

            assertThat(select.projections().get(0))
                    .isInstanceOfSatisfying(Literal.class,
                            literal -> assertThat(literal.isString()).isTrue());
        }
    }

    /** incident — 2026-12-23 MySQL 의 {@code SUM(a) DIV 2} 인 Expression 이 "식을 읽지 못했습니다" 로 거절됐다. */
    @Nested
    @DisplayName("낱말로 쓰는 연산자 — DIV · MOD · XOR")
    class WordOperators {

        @Test
        @DisplayName("읽고 다시 써도 원문 그대로다")
        void keepTheirSpelling() {
            for (String sql : List.of(
                    "SELECT SUM(a) DIV 2 FROM t",
                    "SELECT a MOD 2 FROM t",
                    "SELECT a div 2, a mod 2 FROM t",
                    "SELECT id FROM t WHERE a = 1 XOR b = 2",
                    "SELECT id FROM t WHERE a = 1 xor b = 2",
                    "SELECT id FROM t WHERE a = 1 && b = 2")) {
                assertThat(parse(sql, "mysql").sql(Dialect.of("mysql"))).isEqualTo(sql);
            }
        }

        @Test
        @DisplayName("DIV·MOD 는 곱셈과 같은 세기, XOR 는 OR 와 AND 사이다")
        void bindLikeTheDbDoes() {
            assertThat(parse("a + b DIV 2", "mysql")).isInstanceOf(Add.class);
            assertThat(parse("a DIV 2 * b", "mysql")).isInstanceOf(Mul.class);
            assertThat(parse("a XOR b OR c", "mysql")).isInstanceOf(Or.class);
            assertThat(parse("a AND b XOR c", "mysql").kind()).isEqualTo("Xor");
        }

        @Test
        @DisplayName("값이 이어지지 않으면 별칭이고, 그 연산자가 없는 DB 에서는 전처럼 읽지 않는다")
        void staysAnAliasOtherwise() {
            for (String word : List.of("div", "rlike")) {
                Select select = (Select) parse("SELECT a " + word + " FROM t", "databricks");
                assertThat(select.projections().get(0)).as(word).isInstanceOf(Alias.class);
            }
            assertThatThrownBy(() -> parse("SELECT a DIV 2 FROM t", "postgres"))
                    .isInstanceOf(ParseException.class);
            assertThatThrownBy(() -> parse("SELECT a FROM t WHERE a && b", "postgres"))
                    .isInstanceOf(ParseException.class);
        }
    }

    /** incident — 2026-12-23 {@code COLLATE} 를 읽지 못해, DB 가 실행하는 조회가 문법 오류로 거절됐다. */
    @Test
    @DisplayName("COLLATE 는 읽고, 정렬 규칙 이름은 컬럼 참조로 세지 않는다")
    void collateNamesACollationNotAColumn() {
        String sql = "SELECT nm FROM t ORDER BY nm COLLATE utf8mb4_bin DESC";

        assertThat(parse(sql, "mysql").sql(Dialect.of("mysql"))).isEqualTo(sql);
        assertThat(parse(sql, "mysql").findAll(Column.class))
                .extracting(Column::name).containsOnly("nm");
        assertThat(((Select) parse("SELECT a collate FROM t", "mysql")).projections().get(0))
                .isInstanceOf(Alias.class);
    }

    @Test
    @DisplayName("COLLATE 의 규칙 이름은 따옴표와 스키마 접두까지 철자 그대로 남는다")
    void collationNameKeepsItsSpelling() {
        for (List<String> sample : List.of(
                List.of("SELECT nm COLLATE \"ko-x-icu\" FROM t", "postgres"),
                List.of("SELECT nm COLLATE pg_catalog.\"C\" FROM t", "postgres"),
                List.of("SELECT nm FROM t ORDER BY nm COLLATE Korean_Wansung_CI_AS DESC", "tsql"))) {
            Expression parsed = parse(sample.get(0), sample.get(1));

            assertThat(parsed.sql(Dialect.of(sample.get(1)))).isEqualTo(sample.get(0));
            assertThat(parsed.findAll(Column.class)).as(sample.get(0)).extracting(Column::name).containsOnly("nm");
        }
    }

    @Nested
    @DisplayName("Databricks")
    class DatabricksGrammar {

        @Test
        @DisplayName("FROM 의 쉼표는 CROSS JOIN 이다 — 같은 글자가 방언마다 다른 것을 뜻하는 자리")
        void commaIsACrossJoin() {
            assertThat(parse("SELECT * FROM a, b", "databricks").sql(Dialect.of("databricks")))
                    .contains("CROSS JOIN");
            assertThat(parse("SELECT * FROM a, b", "postgres").sql(Dialect.of("postgres")))
                    .as("postgres 의 쉼표는 이름 없는 조인 그대로다")
                    .doesNotContain("CROSS JOIN");
        }

        @Test
        @DisplayName("백틱 식별자")
        void backtickIdentifiers() {
            roundTrips("SELECT `order date` FROM t", "databricks");
            assertThat(parse("SELECT `c` FROM t", "databricks").sql(Dialect.of("databricks")))
                    .contains("`c`");
        }
    }

    @Nested
    @DisplayName("간격의 값이 식일 때")
    class IntervalOverAnExpression {

        // incident 2026-11-13: 예측 문장의 `INTERVAL (n) DAY` 하나로 문장 전체를 못 읽어, 적합 입력에 바깥 WITH 가 실리지 않았다.
        @Test
        @DisplayName("INTERVAL 식 단위 — 값이 리터럴이 아니어도 바로 뒤에 단위가 오면 간격이다")
        void intervalOverAnExpression() {
            for (String sql : List.of(
                    "SELECT DATE '2026-11-13' + INTERVAL (n) DAY AS d FROM range(0, 49) AS r(n)",
                    "SELECT d + INTERVAL (n * 7) WEEK, d + INTERVAL (-1) DAY FROM t",
                    "SELECT AVG(y) OVER (ORDER BY d RANGE BETWEEN INTERVAL (k) DAY PRECEDING AND CURRENT ROW) FROM t")) {
                roundTrips(sql, "duckdb");
            }
            for (String sql : List.of(
                    "SELECT DATE_ADD(d, INTERVAL (n) DAY) FROM t",
                    "SELECT DATE_ADD(d, INTERVAL n DAY), DATE_SUB(d, INTERVAL t.n * 7 DAY) FROM t")) {
                roundTrips(sql, "mysql");
            }
            assertThat(parse("SELECT d + INTERVAL (n) DAY FROM t", "duckdb").sql(Dialect.of("duckdb")))
                    .isEqualTo("SELECT d + INTERVAL (n) DAY FROM t");
        }

        @Test
        @DisplayName("부호나 연산이 붙은 값은 끊지 않는다 — 끊으면 `interval - 1 AS day` 로 조용히 다르게 읽힌다")
        void aSignedOrComputedAmountIsNotCutShort() {
            Select select = (Select) parse("SELECT DATE_ADD(d, INTERVAL -1 DAY), d + INTERVAL 1 + 1 DAY FROM t", "mysql");

            assertThat(select.findAll(Interval.class)).hasSize(2);
            assertThat(select.findAll(Alias.class)).isEmpty();
            assertThat(select.findAll(Column.class)).extracting(c -> c.name()).containsOnly("d");
        }

        @Test
        @DisplayName("단위가 따라오지 않으면 전과 같다 — 따옴표 안 단위, `interval` 이라는 이름")
        void withoutAFollowingUnitNothingChanges() {
            assertThat(parse("SELECT d + INTERVAL '3 day' FROM t", "postgres").sql(Dialect.of("postgres")))
                    .isEqualTo("SELECT d + INTERVAL '3' DAY FROM t");
            assertThat(parse("SELECT interval, t.interval FROM t", "duckdb").findAll(Interval.class)).isEmpty();
            assertThat(parse("SELECT interval FROM t", "mysql").findAll(Column.class)).hasSize(1);
        }
    }

    @Nested
    @DisplayName("DuckDB · Snowflake · BigQuery")
    class QualifyClause {

        @Test
        @DisplayName("QUALIFY 는 절이다 — 빠뜨리면 조건이 통째로 사라진다")
        void qualifyIsAClause() {
            String sql = "SELECT a FROM t "
                    + "QUALIFY ROW_NUMBER() OVER (PARTITION BY a ORDER BY b) = 1";

            for (String dialect : List.of("duckdb", "snowflake", "bigquery")) {
                roundTrips(sql, dialect);
                assertThat(parse(sql, dialect).node("qualify")).as(dialect).isNotNull();
            }
        }
    }

    @Nested
    @DisplayName("BigQuery · Snowflake")
    class StarModifiers {

        @Test
        @DisplayName("`SELECT * EXCEPT (…)` 의 EXCEPT 는 집합 연산이 아니다 — 괄호 안이 가른다")
        void starExceptIsNotASetOperation() {
            roundTrips("SELECT * EXCEPT (a, b) FROM t", "bigquery");
            roundTrips("SELECT * REPLACE (a + 1 AS b) FROM t", "bigquery");
            roundTrips("SELECT t.* EXCEPT (a) FROM t", "bigquery");
            roundTrips("SELECT a FROM t EXCEPT SELECT b FROM u", "bigquery");
        }

        /** 이 방언은 큰따옴표를 식별자로 <b>읽지 않는다</b> — 그렇게 되돌리면 우리가 못 읽는다. */
        @Test
        @DisplayName("BigQuery 의 백틱 식별자 — 점이 든 세 부분 이름도 한 이름이다")
        void backtickIdentifiers() {
            roundTrips("SELECT `col` FROM `proj.dataset.table`", "bigquery");
            assertThat(parse("SELECT `col` FROM t", "bigquery").sql(Dialect.of("bigquery")))
                    .contains("`col`");
        }
    }

    /**
     * 2026-09-21 실측: SQL 편집기에서 {@code `proj.ds.INFORMATION_SCHEMA.TABLES`} 조회가 "테이블 한정자가
     * 4단계 이상이다" 로 실행 전에 거절됐다. bq CLI 에서는 정상인 질의다.
     */
    @Nested
    @DisplayName("BigQuery 의 INFORMATION_SCHEMA — 네 칸 경로도 테이블 하나다")
    class BigQueryInformationSchema {

        @Test
        @DisplayName("proj.ds.INFORMATION_SCHEMA.view 가 읽히고 원문 그대로 되나온다")
        void fourPartPathParses() {
            String sql = "SELECT ddl FROM proj.ds.INFORMATION_SCHEMA.TABLES WHERE table_name = 'T'";
            Expression tree = parse(sql, "bigquery");

            assertThat(tree.sql(Dialect.of("bigquery"))).isEqualTo(sql);
            Table table = tree.find(Table.class).orElseThrow();
            assertThat(table.name()).isEqualTo("TABLES");
            Identifier db = (Identifier) table.node("db");
            assertThat(db.name()).isEqualTo("ds.INFORMATION_SCHEMA");
            assertThat(((Identifier) table.node("catalog")).name()).isEqualTo("proj");
            // 접은 칸도 원문 자리를 가리켜야 span 편집이 그 이름을 고친다.
            assertThat(sql.substring(db.start(), db.end())).isEqualTo("ds.INFORMATION_SCHEMA");
        }

        @Test
        @DisplayName("백틱으로 감싼 경로도 같은 트리로 되돌아온다")
        void backtickedPathRoundTrips() {
            roundTrips("SELECT ddl FROM `local-llm-poc.css_daquv.INFORMATION_SCHEMA.TABLES`", "bigquery");
            roundTrips("SELECT ddl FROM `proj`.ds.`INFORMATION_SCHEMA`.TABLES", "bigquery");
            assertThat(AstDump.of(parse("SELECT a FROM `p.d.INFORMATION_SCHEMA.TABLES`", "bigquery")))
                    .isEqualTo(AstDump.of(parse("SELECT a FROM `p`.`d`.`INFORMATION_SCHEMA`.`TABLES`", "bigquery")));
        }

        @Test
        @DisplayName("1·2·3칸 한정자와 db.func() 는 그대로다")
        void shorterPathsUnchanged() {
            for (String sql : List.of(
                    "SELECT a FROM t",
                    "SELECT a FROM ds.t",
                    "SELECT a FROM proj.ds.t",
                    "SELECT a FROM `proj.ds.t`",
                    "SELECT a FROM region.INFORMATION_SCHEMA.TABLES",
                    "SELECT a FROM ds.f(1)")) {
                roundTrips(sql, "bigquery");
            }
            Table table = parse("SELECT a FROM proj.ds.t", "bigquery").find(Table.class).orElseThrow();
            assertThat(((Identifier) table.node("db")).name()).isEqualTo("ds");
        }

        @Test
        @DisplayName("다른 방언의 네 칸 경로는 여전히 거절한다 — 접으면 없는 스키마 이름이 된다")
        void otherDialectsStillReject() {
            assertThatThrownBy(() -> parse("SELECT a FROM srv.db.INFORMATION_SCHEMA.TABLES", "tsql"))
                    .isInstanceOf(ParseException.class);
            assertThatThrownBy(() -> parse("SELECT a FROM p.d.x.t", "bigquery"))
                    .isInstanceOf(ParseException.class);
        }
    }

    /**
     * {@code #} 는 방언마다 다른 글자다. 주석인 방언에서 이름의 글자로 읽으면 {@code secret#x} 가 없는 테이블 하나가 되어
     * DB 가 실제로 읽는 {@code secret} 에 Access Rule 이 안 걸린다.
     */
    @Nested
    @DisplayName("# — 줄 주석인 방언과 이름의 글자인 방언")
    class HashCharacter {

        @Test
        @DisplayName("bigquery·mysql 에서 # 는 줄 끝까지 주석이다")
        void lineCommentWhereTheDatabaseSaysSo() {
            for (String dialect : List.of("bigquery", "mysql")) {
                Expression tree = parse("SELECT * FROM secret#x\nWHERE a = 1", dialect);

                assertThat(tree.find(Table.class).orElseThrow().name()).as(dialect).isEqualTo("secret");
                assertThat(tree.node("where")).as(dialect).isNotNull();
                assertThat(parse("SELECT a # 끝\nFROM t", dialect).find(Table.class).orElseThrow().name())
                        .as(dialect).isEqualTo("t");
            }
        }

        @Test
        @DisplayName("tsql·sybase 의 #tmp 와 oracle 의 emp# 는 이름이고, postgres 의 #> 는 연산자다")
        void nameCharacterOrOperatorElsewhere() {
            for (String dialect : List.of("tsql", "sybase")) {
                assertThat(parse("SELECT a FROM #tmp", dialect).find(Table.class).orElseThrow().name())
                        .as(dialect).isEqualTo("#tmp");
            }
            assertThat(parse("SELECT emp# FROM emp", "oracle").findAll(Identifier.class))
                    .extracting(Identifier::name).contains("emp#");
            roundTrips("SELECT doc #> '{a,b}', doc #>> '{a}' FROM t", "postgres");
        }
    }

    /**
     * 줄 주석이 닫히는 글자는 DB 마다 다르다. PostgreSQL·DuckDB 는 {@code \r} 에서도 닫으므로 {@code \n} 까지 주석으로
     * 읽으면 그 뒤의 UNION·다음 문장이 숨는다. MySQL·SQLite 는 {@code \n} 에서만 닫으므로 {@code \r} 에서 닫으면
     * DB 에겐 주석인 {@code '} 가 문자열을 열어 다음 줄의 UNION 이 숨는다. 어느 쪽이든 읽기 전용 판정과 Access Rule 이
     * DB 가 실행하는 글을 못 본다.
     */
    @Nested
    @DisplayName("-- 줄 주석이 닫히는 글자는 방언을 따른다")
    class LineCommentEnd {

        @Test
        @DisplayName("postgres·duckdb 에서 --\\r 뒤의 UNION 과 테이블이 보인다")
        void textAfterBareCrIsSql() {
            for (String dialect : List.of("postgres", "duckdb")) {
                Expression tree = parse("SELECT a FROM allowed_model --\rUNION ALL SELECT secret FROM other_table",
                        dialect);

                assertThat(tree).as(dialect).isInstanceOf(Union.class);
                assertThat(tree.findAll(Table.class)).as(dialect)
                        .extracting(Table::name).containsExactly("allowed_model", "other_table");
            }
        }

        @Test
        @DisplayName("--\\r 뒤의 DELETE 는 SELECT 하나로 읽히지 않는다")
        void statementAfterBareCrIsNotSwallowed() {
            for (String dialect : List.of("postgres", "duckdb")) {
                assertThatThrownBy(() -> parse("SELECT 1 --\r; DELETE FROM t", dialect))
                        .as(dialect).isInstanceOf(ParseException.class);
            }
        }

        @Test
        @DisplayName("mysql·sqlite 에서는 --\\r 뒤도 주석이라 그 안의 따옴표가 다음 줄의 UNION 을 숨기지 않는다")
        void bareCrDoesNotEndCommentWhereDbReadsToNewline() {
            for (String dialect : List.of("mysql", "sqlite")) {
                Expression tree = parse("SELECT a FROM allowed_model -- \rWHERE x = '\n"
                        + "UNION ALL SELECT secret FROM other_table -- '", dialect);

                assertThat(tree).as(dialect).isInstanceOf(Union.class);
                assertThat(tree.findAll(Table.class)).as(dialect)
                        .extracting(Table::name).containsExactly("allowed_model", "other_table");
            }
        }
    }

    /**
     * GoogleSQL 의 인용 이스케이프는 역슬래시뿐이다. 따옴표를 겹쳐 쓰는 다른 방언의 규칙으로 읽고 쓰면 읽은 경계가 DB 와
     * 어긋나고, 다시 쓴 리터럴은 BigQuery 가 거절한다({@code 'O''Brien'} 은 문법 오류다).
     */
    @Nested
    @DisplayName("BigQuery — 문자열·인용 식별자·SAFE_CAST")
    class BigQueryLexical {

        private static Literal onlyLiteral(String sql) {
            return parse(sql, "bigquery").find(Literal.class).orElseThrow();
        }

        private static String regenerated(String sql) {
            return parse(sql, "bigquery").sql(Dialect.of("bigquery"));
        }

        @Test
        @DisplayName("역슬래시 이스케이프를 풀어 읽고 역슬래시로 다시 쓴다")
        void backslashEscapedStrings() {
            assertThat(onlyLiteral("SELECT 'O\\'Brien' FROM t").value()).isEqualTo("O'Brien");
            assertThat(onlyLiteral("SELECT 'a\\\\b' FROM t").value()).isEqualTo("a\\b");
            assertThat(onlyLiteral("SELECT 'a\\nb' FROM t").value()).isEqualTo("a\nb");
            assertThat(onlyLiteral("SELECT \"it's\" FROM t").value()).isEqualTo("it's");

            assertThat(regenerated("SELECT 'O\\'Brien' FROM t")).isEqualTo("SELECT 'O\\'Brien' FROM t");
            assertThat(regenerated("SELECT 'a\\\\b' FROM t")).isEqualTo("SELECT 'a\\\\b' FROM t");
            assertThat(regenerated("SELECT \"it's\" FROM t")).isEqualTo("SELECT 'it\\'s' FROM t");
            for (String sql : List.of("SELECT 'O\\'Brien' FROM t", "SELECT 'a\\\\b\\tc' FROM t",
                    "SELECT \"x\\\"y\" FROM t")) {
                roundTrips(sql, "bigquery");
            }
        }

        @Test
        @DisplayName("삼중 따옴표 문자열은 따옴표와 줄바꿈을 품는다")
        void tripleQuotedStrings() {
            assertThat(onlyLiteral("SELECT '''it's''' FROM t").value()).isEqualTo("it's");
            assertThat(onlyLiteral("SELECT \"\"\"a\n\"b\" c\"\"\" FROM t").value()).isEqualTo("a\n\"b\" c");
            assertThat(regenerated("SELECT '''it's''' FROM t")).isEqualTo("SELECT 'it\\'s' FROM t");
            // 안쪽의 ) 와 -- 는 문자열이다 — 경계를 놓치면 그 뒤가 SQL 로 읽힌다.
            assertThat(parse("SELECT '''a) -- b''' AS c FROM t", "bigquery").find(Table.class).orElseThrow().name())
                    .isEqualTo("t");
        }

        @Test
        @DisplayName("raw 문자열은 원문이 곧 값이고 raw 로 되나온다")
        void rawStrings() {
            assertThat(onlyLiteral("SELECT r'\\d+' FROM t").value()).isEqualTo("\\d+");
            assertThat(regenerated("SELECT REGEXP_CONTAINS(a, r'\\d+') FROM t"))
                    .isEqualTo("SELECT REGEXP_CONTAINS(a, r'\\d+') FROM t");
            assertThat(regenerated("SELECT r\"it's\" FROM t")).isEqualTo("SELECT 'it\\'s' FROM t");
        }

        @Test
        @DisplayName("백틱 식별자 안의 백틱은 역슬래시로 이스케이프한다 — 겹친 백틱은 이름 둘이다")
        void backtickEscapes() {
            assertThat(parse("SELECT `a\\`b` FROM t", "bigquery").findAll(Identifier.class))
                    .extracting(Identifier::name).contains("a`b");
            assertThat(regenerated("SELECT `a\\`b` FROM t")).isEqualTo("SELECT `a\\`b` FROM t");
            assertThat(parse("SELECT * FROM `secret``x`", "bigquery").find(Table.class).orElseThrow().name())
                    .isEqualTo("secret");
        }

        @Test
        @DisplayName("SAFE_CAST 는 SAFE_CAST 로 되나온다 — 이 방언에 TRY_CAST 는 없다")
        void safeCast() {
            String sql = "SELECT SAFE_CAST(a AS INT64) FROM t";

            roundTrips(sql, "bigquery");
            assertThat(regenerated(sql)).isEqualTo(sql);
            assertThat(parse("SELECT TRY_CAST(a AS INT) FROM t", "snowflake").sql(Dialect.of("snowflake")))
                    .isEqualTo("SELECT TRY_CAST(a AS INT) FROM t");
        }

        @Test
        @DisplayName("밖에서 온 값의 리터럴 — 역슬래시는 이스케이프해 받고 제어문자는 받지 않는다")
        void untrustedLiterals() {
            Dialect bigquery = Dialect.of("bigquery");

            assertThat(bigquery.untrustedStringLiteral("O'Brien")).isEqualTo("'O\\'Brien'");
            assertThat(bigquery.untrustedStringLiteral("a\\' OR 1=1 --")).isEqualTo("'a\\\\\\' OR 1=1 --'");
            assertThat(bigquery.untrustedStringLiteral("a\nb")).isNull();
            // 다시 읽으면 값 그대로다 — 리터럴 밖으로 새지 않았다.
            assertThat(((Literal) ((Select) parse("SELECT " + bigquery.untrustedStringLiteral("a\\' OR 1=1 --"),
                    "bigquery")).projections().get(0)).value()).isEqualTo("a\\' OR 1=1 --");

            Dialect postgres = Dialect.of("postgres");
            assertThat(postgres.untrustedStringLiteral("O'Brien")).isEqualTo("'O''Brien'");
            assertThat(postgres.untrustedStringLiteral("a\\b")).isNull();
        }

        @Test
        @DisplayName("백틱 경로는 마지막 조각이 토큰 전체를 가리키고 앞 조각이 그 토큰을 나눠 쓴다")
        void pathTokenSpan() {
            String sql = "SELECT a FROM `p.d.t` x";
            Table table = parse(sql, "bigquery").find(Table.class).orElseThrow();

            assertThat(sql.substring(table.identifier().start(), table.identifier().end())).isEqualTo("`p.d.t`");
            assertThat(table.qualifiersInNameToken()).extracting(Identifier::name).containsExactly("p", "d");

            Table mixed = parse("SELECT a FROM p.`d.t`", "bigquery").find(Table.class).orElseThrow();
            assertThat(mixed.qualifiersInNameToken()).extracting(Identifier::name).containsExactly("d");
            Table separate = parse("SELECT a FROM `p.d`.t", "bigquery").find(Table.class).orElseThrow();
            assertThat(separate.qualifiersInNameToken()).isEmpty();
        }
    }

    /**
     * 역슬래시가 문자열 안의 이스케이프인 방언에서 다시 쓴 리터럴은 원문 그대로다. 따옴표만 겹쳐 되쓰면 {@code '\\''…'}
     * 가 {@code '\''…'} 로 나가 DB 가 {@code \'} 뒤의 {@code '} 에서 리터럴을 닫고 나머지를 SQL 로 실행한다 — 고친 조각은
     * 원문에 다시 끼워지므로 Access Rule 이 본 문장과 DB 가 실행하는 문장이 갈린다.
     */
    @Nested
    @DisplayName("역슬래시 이스케이프 방언 — 다시 쓴 문자열 리터럴이 원문의 경계를 지킨다")
    class BackslashEscapedRegeneration {

        private static final String BREAKOUT = "SELECT '\\\\'' OR 1=1 -- ' FROM t";

        private static String regenerated(String sql, String dialect) {
            return parse(sql, dialect).sql(Dialect.of(dialect));
        }

        @Test
        @DisplayName("역슬래시 짝과 겹친 따옴표가 섞인 리터럴은 원문 그대로 되나온다")
        void escapedQuoteAfterEscapedBackslashStaysInside() {
            for (String dialect : List.of("mysql", "databricks", "clickhouse", "snowflake")) {
                assertThat(regenerated(BREAKOUT, dialect)).as(dialect).isEqualTo(BREAKOUT);
                assertThat(regenerated("SELECT 'O\\'Brien', 'a\\\\b\\tc' FROM t", dialect)).as(dialect)
                        .isEqualTo("SELECT 'O\\'Brien', 'a\\\\b\\tc' FROM t");
                roundTrips(BREAKOUT, dialect);
            }
            assertThat(regenerated("SELECT \"it's\", \"x\\\"y\" FROM t", "mysql"))
                    .isEqualTo("SELECT 'it''s', 'x\\\"y' FROM t");
            assertThat(regenerated("SELECT N'\\\\'' OR 1=1 -- ' FROM t", "mysql"))
                    .isEqualTo("SELECT N'\\\\'' OR 1=1 -- ' FROM t");
        }

        @Test
        @DisplayName("postgres 는 E'…' 에서만 역슬래시가 짝이다 — 평범한 문자열의 역슬래시는 글자다")
        void escapeStringsOnlyWithPrefix() {
            String escaped = "SELECT E'\\\\'' OR 1=1 -- ' FROM t";
            assertThat(regenerated(escaped, "postgres")).isEqualTo(escaped);
            roundTrips(escaped, "postgres");

            String plain = "SELECT 'a\\''' FROM t";
            assertThat(parse(plain, "postgres").find(Literal.class).orElseThrow().value()).isEqualTo("a\\'");
            assertThat(regenerated(plain, "postgres")).isEqualTo(plain);
        }

        @Test
        @DisplayName("인용 식별자 안의 역슬래시는 글자다 — 뒤의 겹친 백틱과 묶지 않는다")
        void backslashInsideIdentifierIsText() {
            String sql = "SELECT `a\\``b` FROM t";

            assertThat(parse(sql, "mysql").findAll(Identifier.class))
                    .extracting(Identifier::name).contains("a\\`b");
            assertThat(regenerated(sql, "mysql")).isEqualTo(sql);
        }

        @Test
        @DisplayName("값 끝의 짝 없는 역슬래시는 겹쳐 쓴다 — 닫는 따옴표를 묶지 않는다")
        void trailingBackslashDoesNotSwallowTheClosingQuote() {
            String literal = Dialect.of("mysql").stringLiteral("a\\");

            assertThat(literal).isEqualTo("'a\\\\'");
            assertThat(parse("SELECT " + literal + " FROM t", "mysql").find(Table.class).orElseThrow().name())
                    .isEqualTo("t");
            assertThat(Dialect.of("postgres").stringLiteral("a\\")).isEqualTo("'a\\'");
        }
    }

    /**
     * 2026-08-26 실측: 재생성이 인용 식별자를 방언과 무관하게 큰따옴표로만 냈다. bigquery 에서
     * {@code `ds`} 가 {@code "ds"} 로 나갔고, 거기서 큰따옴표는 식별자가 아니라 문자열이다 —
     * 에러 없이 다른 뜻이 된다. 식별자 조각을 다시 찍어 원문에 끼우는 자리가 셋 있다
     * (SL 이름 변경 전파 · RLS 술어 한정 · IN 목록 쪼개기).
     */
    @Nested
    @DisplayName("인용 식별자는 읽은 방언의 인용 부호로 되나온다")
    class IdentifierQuoting {

        @Test
        @DisplayName("백틱 방언은 백틱으로 — 큰따옴표로 내면 문자열이 된다")
        void backtickDialectsKeepBacktick() {
            for (String dialect : List.of("bigquery", "mysql", "databricks")) {
                assertThat(parse("SELECT `a b` FROM t", dialect).sql(Dialect.of(dialect)))
                        .as(dialect)
                        .isEqualTo("SELECT `a b` FROM t");
                roundTrips("SELECT `a b` FROM `t x`", dialect);
            }
        }

        @Test
        @DisplayName("큰따옴표 방언은 큰따옴표로")
        void doubleQuoteDialectsKeepDoubleQuote() {
            for (String dialect : List.of("postgres", "oracle", "snowflake", "duckdb", "tsql")) {
                assertThat(parse("SELECT \"a b\" FROM t", dialect).sql(Dialect.of(dialect)))
                        .as(dialect)
                        .isEqualTo("SELECT \"a b\" FROM t");
                roundTrips("SELECT \"a b\" FROM \"t x\"", dialect);
            }
        }

        @Test
        @DisplayName("인용 부호가 이름 안에 있으면 겹쳐 쓴다")
        void closingQuoteInsideNameIsDoubled() {
            assertThat(parse("SELECT \"a\"\"b\" FROM t", "postgres").sql(Dialect.of("postgres")))
                    .isEqualTo("SELECT \"a\"\"b\" FROM t");
            assertThat(parse("SELECT `a``b` FROM t", "mysql").sql(Dialect.of("mysql")))
                    .isEqualTo("SELECT `a``b` FROM t");
        }
    }
    @Nested
    @DisplayName("ClickHouse")
    class ClickHouseGrammar {

        @Test
        @DisplayName("FINAL 은 별칭이 아니라 병합 완료본을 읽으라는 지시다")
        void finalIsNotAnAlias() {
            for (String sql : List.of(
                    "SELECT * FROM events FINAL",
                    "SELECT COUNT(*) FROM events FINAL WHERE dt > '2026-01-01'")) {
                roundTrips(sql, "clickhouse");
            }

            Select select = (Select) parse("SELECT * FROM events FINAL", "clickhouse");
            assertThat(select.node("from").node("this").node("alias"))
                    .as("별칭으로 읽히면 중복 행이 섞인 결과가 에러 없이 나온다")
                    .isNull();
            assertThat(select.sql(Dialect.of("clickhouse")))
                    .isEqualTo("SELECT * FROM events FINAL");
        }

        @Test
        @DisplayName("ARRAY JOIN 은 조인이 아니라 배열을 행으로 펴는 절이다")
        void arrayJoinIsNotACrossJoin() {
            for (String sql : List.of(
                    "SELECT user_id, tag FROM events ARRAY JOIN tags AS tag",
                    "SELECT user_id, tag FROM events LEFT ARRAY JOIN tags AS tag")) {
                roundTrips(sql, "clickhouse");
            }

            assertThat(parse("SELECT user_id, tag FROM events ARRAY JOIN tags AS tag", "clickhouse")
                    .sql(Dialect.of("clickhouse")))
                    .as("쉼표로 내면 크로스 조인이 되어 행 수가 통째로 달라진다")
                    .isEqualTo("SELECT user_id, tag FROM events ARRAY JOIN tags AS tag");
        }

        @Test
        @DisplayName("ASOF·ANY·GLOBAL 은 조인 수식어라 좌변의 별칭이 아니다")
        void joinModifiersAreNotAliases() {
            for (String sql : List.of(
                    "SELECT id FROM t1 ASOF JOIN t2 ON t1.id = t2.id AND t1.dt >= t2.dt",
                    "SELECT id FROM t1 ANY LEFT JOIN t2 USING (id)",
                    "SELECT a.id FROM events AS a GLOBAL JOIN users AS u ON a.user_id = u.id",
                    "SELECT user_id FROM events WHERE user_id GLOBAL IN (SELECT id FROM users)")) {
                roundTrips(sql, "clickhouse");
            }

            Select select = (Select) parse(
                    "SELECT id FROM t1 ASOF JOIN t2 ON t1.id = t2.id", "clickhouse");
            assertThat(select.node("from").node("this").node("alias"))
                    .as("ASOF 가 별칭이 되면 조인의 종류가 조용히 사라진다")
                    .isNull();
        }

        @Test
        @DisplayName("GLOBAL NOT IN 은 부정해도 GLOBAL 을 잃지 않는다")
        void globalNotIn() {
            for (String sql : List.of(
                    "SELECT user_id FROM events WHERE user_id GLOBAL NOT IN (SELECT id FROM users)",
                    "SELECT user_id FROM events WHERE user_id GLOBAL NOT IN (1, 2)")) {
                roundTrips(sql, "clickhouse");
            }

            String sql = "SELECT user_id FROM events WHERE user_id GLOBAL NOT IN (SELECT id FROM users)";
            assertThat(parse(sql, "clickhouse").sql(Dialect.of("clickhouse")))
                    .as("GLOBAL 이 빠지면 분산 실행이 우변을 샤드마다 다시 계산한다")
                    .isEqualTo(sql);
        }

        @Test
        @DisplayName("LIMIT n BY 는 질의 전체가 아니라 그룹마다의 상한이다")
        void limitByGroup() {
            for (String sql : List.of(
                    "SELECT user_id, dt FROM events ORDER BY dt DESC LIMIT 1 BY user_id",
                    "SELECT user_id FROM events ORDER BY dt LIMIT 2, 3 BY user_id")) {
                roundTrips(sql, "clickhouse");
            }
        }

        @Test
        @DisplayName("PREWHERE·SETTINGS·FORMAT·WITH TOTALS — 버리면 계획·설정·행 수가 달라진다")
        void tailClausesSurvive() {
            for (String sql : List.of(
                    "SELECT user_id FROM events PREWHERE dt > '2026-01-01' WHERE amount > 10",
                    "SELECT COUNT(*) FROM events SETTINGS max_threads = 4",
                    "SELECT user_id FROM events LIMIT 10 SETTINGS max_block_size = 100",
                    "SELECT id FROM users WHERE country = 'KR' FORMAT JSON",
                    "SELECT COUNT(*) FROM events GROUP BY user_id WITH TOTALS")) {
                roundTrips(sql, "clickhouse");
            }
        }

        @Test
        @DisplayName("파라메트릭 집계는 괄호 두 벌이고, 앞 벌이 파라미터다")
        void parametricAggregates() {
            for (String sql : List.of(
                    "SELECT quantile(0.5)(amount) FROM orders",
                    "SELECT quantiles(0.5, 0.9)(amount) FROM orders")) {
                roundTrips(sql, "clickhouse");
            }

            assertThat(parse("SELECT quantile(0.5)(amount) FROM orders", "clickhouse")
                    .sql(Dialect.of("clickhouse")))
                    .isEqualTo("SELECT quantile(0.5)(amount) FROM orders");
        }

        @Test
        @DisplayName("`->` 는 람다다 — JSON 추출로 읽으면 조용히 다른 트리가 된다")
        void arrowIsLambda() {
            roundTrips("SELECT arrayMap(x -> x + 1, arr) FROM t", "clickhouse");
            assertThat(parse("SELECT arrayMap(x -> x + 1, arr) FROM t", "clickhouse")
                    .sql(Dialect.of("clickhouse")))
                    .isEqualTo("SELECT arrayMap(x -> x + 1, arr) FROM t");
        }

        /**
         * 왕복만으로는 안 잡힌다 — 우리 파서가 {@code NULLABLE} 도 읽어 주므로 자기 일관성으로
         * 초록이 된다. 서버가 받는 철자인지는 <b>생성 문자열</b>을 봐야 갈린다.
         */
        @Test
        @DisplayName("타입 이름을 이 방언 철자로 되쓴다 — 대문자로 내면 서버가 거절한다")
        void typeNamesKeepServerSpelling() {
            for (String sql : List.of(
                    "SELECT CAST(a AS Nullable(String)) FROM t",
                    "SELECT CAST(amount AS Int64) FROM orders",
                    "SELECT CAST(a AS UInt64) FROM t",
                    "SELECT CAST(a AS Float64) FROM t",
                    "SELECT CAST(a AS FixedString(4)) FROM t",
                    "SELECT CAST(a AS LowCardinality(String)) FROM t",
                    "SELECT CAST(a AS String) FROM t",
                    "SELECT CAST(a AS Bool) FROM t")) {
                assertThat(parse(sql, "clickhouse").sql(Dialect.of("clickhouse"))).isEqualTo(sql);
            }
        }

        @Test
        @DisplayName("LIMIT n, m BY 는 한 절로 되쓴다 — 오프셋을 떼면 서버가 거절한다")
        void limitByKeepsOffsetBeforeBy() {
            assertThat(parse("SELECT user_id FROM events ORDER BY dt LIMIT 2, 3 BY user_id", "clickhouse")
                    .sql(Dialect.of("clickhouse")))
                    .isEqualTo("SELECT user_id FROM events ORDER BY dt LIMIT 2, 3 BY user_id");
        }

        @Test
        @DisplayName("SAMPLE·튜플 원소 번호")
        void sampleAndTupleIndex() {
            for (String sql : List.of(
                    "SELECT COUNT(*) FROM events SAMPLE 0.1",
                    "SELECT COUNT(*) FROM events SAMPLE 1000",
                    "SELECT tuple(a, b).1 FROM t")) {
                roundTrips(sql, "clickhouse");
            }
        }
    }


    /**
     * SOQL 은 SQL 이 아니라 객체 질의어다 — SQL 문법으로 읽으면 에러 없이 다른 트리가 된다: 날짜 값이 뺄셈으로, 날짜 낱말이
     * 컬럼으로(카탈로그 검증이 정상 질의를 거절한다), 관계 경로가 테이블 한정으로. 그래서 왕복만이 아니라 <b>무엇으로 읽었는지</b>를
     * 잠근다.
     */
    @Nested
    @DisplayName("SOQL")
    class SoqlGrammar {

        private static List<String> columnNames(String sql) {
            return parse(sql, "soql").findAll(Column.class).stream().map(Column::name).toList();
        }

        @Test
        @DisplayName("따옴표 없는 날짜·시각은 값 하나다 — 뺄셈도 컬럼도 아니다")
        void unquotedTemporalsAreOneValue() {
            for (String value : List.of("2024-01-15", "2005-10-08T01:02:03Z", "2024-01-01T00:00:00.000+09:00",
                    "2024-01-01T00:00:00-0800")) {
                String sql = "SELECT Id FROM Account WHERE CreatedDate > " + value;
                Expression parsed = parse(sql, "soql");

                assertThat(parsed.find(Var.class).orElseThrow().string("this")).isEqualTo(value);
                assertThat(parsed.find(Sub.class)).as(value).isEmpty();
                assertThat(parsed.sql(Dialect.of("soql"))).isEqualTo(sql);
            }
        }

        @Test
        @DisplayName("날짜 낱말(TODAY · LAST_N_DAYS:30)은 값이다 — 컬럼으로 읽히지 않는다")
        void dateLiteralsAreNotColumns() {
            assertThat(columnNames("SELECT Id FROM Account WHERE CreatedDate = TODAY")).containsExactly("Id", "CreatedDate");
            assertThat(columnNames("SELECT Id FROM Opportunity WHERE CloseDate = LAST_N_DAYS:30"))
                    .containsExactly("Id", "CloseDate");
            assertThat(parse("SELECT Id FROM Opportunity WHERE CloseDate = LAST_N_DAYS:30", "soql")
                    .sql(Dialect.of("soql"))).isEqualTo("SELECT Id FROM Opportunity WHERE CloseDate = LAST_N_DAYS:30");
            // 다른 방언에서는 여전히 이름이다.
            assertThat(parse("SELECT today FROM t", "postgres").find(Column.class)).isPresent();
        }

        @Test
        @DisplayName("관계 경로는 컬럼 하나다 — 마지막 조각이 field, 앞은 관계 이름이다")
        void relationshipPathIsOneColumn() {
            Column column = parse("SELECT Account.Owner.Name FROM Contact", "soql").find(Column.class).orElseThrow();

            assertThat(column.name()).isEqualTo("Name");
            assertThat(column.qualifier()).isEqualTo("Owner");
            assertThat(((Identifier) column.node("db")).name()).isEqualTo("Account");
        }

        @Test
        @DisplayName("관계 경로는 길이와 무관하게 쓴 순서대로 다 들고, 그대로 다시 낸다")
        void longRelationshipPathKeepsEveryPart() {
            String sql = "SELECT c.Account.Owner.Manager.Manager.Manager.Name FROM Contact c";
            Expression parsed = parse(sql, "soql");

            assertThat(parsed.find(Column.class).orElseThrow().path()).extracting(Identifier::name)
                    .containsExactly("c", "Account", "Owner", "Manager", "Manager", "Manager", "Name");
            assertThat(parsed.sql(Dialect.of("soql"))).isEqualTo(sql);
        }

        @Test
        @DisplayName("INCLUDES · EXCLUDES 는 다중 선택 picklist 대조다")
        void picklistComparisons() {
            String sql = "SELECT Id FROM CustObj__c WHERE MSP1__c INCLUDES ('AAA;BBB', 'CCC') AND MSP1__c EXCLUDES ('D')";
            Expression parsed = parse(sql, "soql");

            assertThat(parsed.findAll(Includes.class)).extracting(i -> i.string("op"))
                    .containsExactly("INCLUDES", "EXCLUDES");
            assertThat(parsed.sql(Dialect.of("soql"))).isEqualTo(sql);
        }

        @Test
        @DisplayName("WITH SECURITY_ENFORCED 는 다시 써도 남는다 — 버리면 field 권한 검사 없이 돈다")
        void withSecurityEnforcedSurvivesRegeneration() {
            String sql = "SELECT Id, Name FROM Account WHERE Name = 'Acme' WITH SECURITY_ENFORCED ORDER BY Name LIMIT 10";

            assertThat(parse(sql, "soql").sql(Dialect.of("soql"))).isEqualTo(sql);
        }

        @Test
        @DisplayName("별칭은 AS 없이 낸다 — SOQL 은 AS 를 받지 않는다")
        void aliasesWithoutAs() {
            String sql = "SELECT Name, MAX(Amount) top FROM Opportunity o GROUP BY Name";

            assertThat(parse(sql, "soql").sql(Dialect.of("soql"))).isEqualTo(sql);
        }

        @Test
        @DisplayName("FIELDS(ALL) 의 인자는 컬럼이 아니다")
        void fieldsArgumentIsAWord() {
            assertThat(columnNames("SELECT FIELDS(STANDARD) FROM Account")).isEmpty();
        }

        @Test
        @DisplayName("Case 는 표준 객체 이름이다 — CASE 식으로 읽히지 않는다")
        void caseIsAnObjectName() {
            assertThat(parse("SELECT Id, Case.Subject FROM CaseComment", "soql").find(Column.class)).isPresent();
            assertThat(parse("SELECT Id FROM Case", "soql").find(Table.class).orElseThrow().name()).isEqualTo("Case");
        }

        @Test
        @DisplayName("문자열은 역슬래시로 막는다 — 겹친 따옴표로 내면 SOQL 은 거기서 문자열을 닫는다")
        void stringsEscapeWithBackslash() {
            String sql = "SELECT Id FROM Account WHERE Name = 'O\\'Brien'";

            assertThat(parse(sql, "soql").sql(Dialect.of("soql"))).isEqualTo(sql);
            assertThat(Dialect.of("soql").untrustedStringLiteral("O'Brien")).isEqualTo("'O\\'Brien'");
            assertThat(Dialect.of("soql").untrustedStringLiteral("a\\' OR Id != null")).isNull();
        }
    }
}
