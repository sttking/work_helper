package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sql.analyze.SqlReferences.ColumnRef;
import com.daquv.quvi.service.sql.analyze.SqlReferences.References;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — SQL 이 <b>실제로 참조하는</b> 테이블·컬럼. 이 값이 SL 카탈로그 검증의
 * 입력이라, 넘치면 <b>등록이 거부되고</b>(존재하지 않는 model 을 참조한다고 판정) 모자라면
 * 검증이 통과해선 안 될 것을 통과시킨다.
 *
 * Purpose: incident (2026-07-22) — 상관 서브쿼리 안의 바깥 별칭({@code A.x})이 현재 블록에서만
 * 해소되다 실패해 raw 별칭이 테이블로 방출됐고, 카탈로그 검증이 "references unknown model 'A'"
 * 로 등록을 거부했다.
 *
 * Purpose: incident (2026-12-02) — SELECT 별칭과 같은 이름의 입력 컬럼({@code SUM(amt) AS amt}, {@code TRIM(c) AS c})이
 * 별칭 자기-참조로 오인돼 참조에서 빠졌다. 오류 없이 SL 컬럼 삭제·이름 변경 영향, 분석 근거의 사용 컬럼, Gold SQL 의
 * 없는 컬럼 검증 목록만 짧아졌다.
 *
 * Rule: SL-C2
 */
@DisplayName("참조 추출 — 이름 해소를 거친 테이블·컬럼")
class SqlReferencesTest {

    private static References refs(String sql) {
        return refs(sql, null);
    }

    private static References refs(String sql, Map<String, Object> manifest) {
        return refs(sql, "postgres", manifest);
    }

    private static References refs(String sql, String dialectToken, Map<String, Object> manifest) {
        Dialect dialect = Dialect.of(dialectToken);
        return SqlReferences.extract(SqlAst.parseOne(sql, dialect), dialect, manifest);
    }

    private static Set<String> columnNames(References references) {
        return references.columns().stream().map(ColumnRef::column).collect(Collectors.toSet());
    }

    private static Set<Tuple> signatures(References references) {
        return references.columns().stream()
                .map(column -> Tuple.tuple(column.table(), column.column()))
                .collect(Collectors.toSet());
    }

    @Nested
    @DisplayName("기본")
    class Baseline {

        @Test
        @DisplayName("단순 SELECT")
        void simpleSelect() {
            References references = refs("SELECT id FROM users");

            assertThat(references.tables()).containsExactly("users");
            assertThat(signatures(references)).contains(Tuple.tuple(null, "id"));
        }

        @Test
        @DisplayName("별칭은 실테이블 이름으로 정규화된다")
        void aliasIsNormalizedToTheRealTable() {
            References references = refs("SELECT u.id, o.amount FROM users u "
                    + "JOIN orders o ON u.id = o.user_id WHERE o.amount > 100");

            assertThat(references.tables()).containsExactly("orders", "users");
            assertThat(signatures(references))
                    .contains(Tuple.tuple("users", "id"), Tuple.tuple("orders", "amount"));
        }

        @Test
        @DisplayName("서브쿼리 안의 소스도 참조다")
        void subqueryInWhere() {
            References references = refs("SELECT u.id FROM users u "
                    + "WHERE u.id IN (SELECT user_id FROM blacklist)");

            assertThat(references.tables()).containsExactly("blacklist", "users");
        }
    }

    @Nested
    @DisplayName("CTE·파생 테이블 — 질의 안에서만 사는 이름")
    class QueryInternalNames {

        @Test
        @DisplayName("CTE 이름은 참조가 아니다 — 밑바탕 테이블만 남는다")
        void cteNameIsNotAReference() {
            References references = refs("WITH recent AS "
                    + "(SELECT id FROM orders WHERE base_dt >= '20251201') SELECT id FROM recent");

            assertThat(references.tables()).containsExactly("orders").doesNotContain("recent");
        }

        @Test
        @DisplayName("CTE 가 CTE 를 참조해도 밑바탕만 남는다")
        void chainedCtes() {
            References references = refs("WITH monthly_data AS ("
                    + "  SELECT ym, SUM(wgt) AS total_wgt FROM raw_monthly "
                    + "  WHERE gbn_l1 <> 'X' GROUP BY ym"
                    + "), pivoted AS ("
                    + "  SELECT MAX(CASE WHEN ym = '2024-12' THEN total_wgt END) AS wgt_202412 "
                    + "  FROM monthly_data"
                    + ") SELECT wgt_202412 FROM pivoted");

            assertThat(references.tables()).containsExactly("raw_monthly")
                    .doesNotContain("monthly_data", "pivoted");
        }

        @Test
        @DisplayName("CTE 의 projection 별칭은 컬럼이 아니다")
        void cteProjectionAliasesAreNotColumns() {
            References references = refs("WITH monthly_data AS ("
                    + "  SELECT ym, SUM(wgt) AS total_wgt FROM raw_monthly GROUP BY ym"
                    + ") SELECT total_wgt FROM monthly_data");

            assertThat(columnNames(references)).contains("ym", "wgt")
                    .doesNotContain("total_wgt", "wgt_202412");
        }

        @Test
        @DisplayName("한정자가 CTE 면 그 컬럼 참조 자체가 빠진다")
        void columnQualifiedByACteIsExcluded() {
            References references = refs("WITH cte AS (SELECT a FROM real_table) SELECT cte.a FROM cte");

            assertThat(references.tables()).containsExactly("real_table");
            assertThat(signatures(references))
                    .contains(Tuple.tuple(null, "a"))
                    .doesNotContain(Tuple.tuple("cte", "a"));
        }

        @Test
        @DisplayName("파생 테이블의 별칭과 그 projection 도 마찬가지다")
        void derivedTableAliasIsExcluded() {
            References references = refs("SELECT t.x FROM (SELECT a AS x FROM real_table) t");

            assertThat(references.tables()).containsExactly("real_table").doesNotContain("t");
            assertThat(columnNames(references)).contains("a").doesNotContain("x");
        }

        @Test
        @DisplayName("실테이블과 CTE 가 섞이면 한정자 없는 컬럼은 남긴다")
        void unqualifiedColumnSurvivesWhenAPhysicalSourceExists() {
            // 모호하지만 보수적으로 남긴다 — 빠뜨리는 쪽의 위험이 더 크다.
            References references = refs("WITH cte AS (SELECT a FROM t1) "
                    + "SELECT y FROM t2 JOIN cte ON t2.id = cte.id");

            assertThat(references.tables()).contains("t1", "t2").doesNotContain("cte");
            assertThat(columnNames(references)).contains("y");
        }
    }

    @Nested
    @DisplayName("projection 별칭 자기-참조")
    class AliasSelfReference {

        @Test
        @DisplayName("GROUP BY 가 SELECT 별칭을 되짚는 것은 컬럼이 아니다")
        void groupByAliasSelfReference() {
            References references = refs("SELECT "
                    + "CASE WHEN SUBSTR(irn_code, 1, 1) = 'S' THEN 'STS' ELSE '기타' END AS 대강종, "
                    + "type, SUM(wgt) AS total_wgt FROM POC_PRODUCT_WIP_MONTHLY "
                    + "WHERE ym = '2024-12' GROUP BY 대강종, type");

            assertThat(columnNames(references)).contains("irn_code", "type", "wgt", "ym")
                    .doesNotContain("대강종", "total_wgt");
        }

        @Test
        @DisplayName("ORDER BY 도 마찬가지다")
        void orderByAliasSelfReference() {
            References references = refs("SELECT a + b AS sum_ab FROM t ORDER BY sum_ab");

            assertThat(columnNames(references)).contains("a", "b").doesNotContain("sum_ab");
        }

        @Test
        @DisplayName("별칭이 아닌 진짜 컬럼은 남는다 — 과잉 차단 방지")
        void bareColumnProjectionIsKept() {
            assertThat(columnNames(refs("SELECT a FROM t GROUP BY a"))).contains("a");
        }

        @Test
        @DisplayName("CTE 안의 자기-참조도 같다")
        void selfReferenceInsideACte() {
            References references = refs("WITH base AS ("
                    + "  SELECT CASE WHEN ym = '2024-12' THEN 'A' ELSE 'B' END AS bucket, "
                    + "         SUM(wgt) AS total_wgt FROM raw GROUP BY bucket"
                    + ") SELECT bucket, total_wgt FROM base ORDER BY bucket");

            assertThat(references.tables()).containsExactly("raw");
            assertThat(columnNames(references)).contains("ym", "wgt")
                    .doesNotContain("bucket", "total_wgt");
        }
    }

    @Nested
    @DisplayName("SELECT 별칭과 같은 이름의 입력 컬럼")
    class SameNameAlias {

        @Test
        @DisplayName("투영 안쪽의 입력 컬럼은 별칭과 이름이 같아도 참조다")
        void inputColumnInsideTheProjectionIsKept() {
            References references = refs("SELECT TRIM(cust_nm) AS cust_nm, SUM(amt) AS amt FROM orders "
                    + "WHERE ord_dt >= DATE '2026-01-01' GROUP BY TRIM(cust_nm)");

            assertThat(columnNames(references)).containsExactlyInAnyOrder("cust_nm", "amt", "ord_dt");
        }

        @Test
        @DisplayName("WHERE 의 컬럼은 별칭을 부를 수 없는 절이라 별칭과 같은 이름이어도 참조다")
        void whereColumnIsKept() {
            References references = refs("SELECT SUM(amount) AS amount FROM orders WHERE amount > 0");

            assertThat(columnNames(references)).containsExactly("amount");
        }

        @Test
        @DisplayName("함수 인자의 컬럼도 참조다")
        void functionArgumentIsKept() {
            References references = refs("SELECT NVL(x, 0) AS x FROM t", "oracle", null);

            assertThat(columnNames(references)).containsExactly("x");
        }

        @Test
        @DisplayName("별칭을 부를 수 있는 절의 이름은 여전히 별칭이다 — GROUP BY·ORDER BY·HAVING")
        void clausesThatCallAliasesStayExcluded() {
            References references = refs("SELECT region AS r, SUM(amt) AS total FROM t "
                    + "GROUP BY r HAVING total > 0 ORDER BY total");

            assertThat(columnNames(references)).containsExactlyInAnyOrder("region", "amt")
                    .doesNotContain("r", "total");
        }

        @Test
        @DisplayName("같은 이름이어도 GROUP BY·ORDER BY 의 이름은 별칭으로 보고 입력 컬럼은 투영 안쪽에서 센다")
        void sameNameInAliasableClauseCountsOnceFromTheProjection() {
            References references = refs("SELECT TRIM(cust_nm) AS cust_nm FROM orders "
                    + "GROUP BY cust_nm ORDER BY cust_nm");

            assertThat(references.columns()).extracting(ColumnRef::column).containsExactly("cust_nm");
        }

        @Test
        @DisplayName("별칭을 부를 수 있는 절에만 있으면 입력 컬럼이 아니다")
        void aliasableClauseOnlyIsNotAnInputColumn() {
            References references = refs("SELECT a + b AS s FROM t GROUP BY s");

            assertThat(columnNames(references)).containsExactlyInAnyOrder("a", "b");
        }
    }

    @Nested
    @DisplayName("상관 서브쿼리 — 바깥 별칭은 조상에서 해소된다")
    class CorrelatedSubquery {

        @Test
        @DisplayName("바깥 별칭이 바깥 테이블 이름으로 해소된다")
        void outerAliasResolvesToTheOuterTable() {
            References references = refs("SELECT a.pay_no, "
                    + "(SELECT COUNT(*) FROM pay_detail s WHERE s.pay_no = a.pay_no) AS c "
                    + "FROM pay_master a");

            assertThat(signatures(references))
                    .contains(Tuple.tuple("pay_master", "pay_no"), Tuple.tuple("pay_detail", "pay_no"))
                    .doesNotContain(Tuple.tuple("a", "pay_no"));
            assertThat(references.tables()).containsExactly("pay_detail", "pay_master");
        }

        @Test
        @DisplayName("바깥 projection 에 없는 컬럼도 서브쿼리 참조만으로 귀속된다")
        void referenceOnlyInsideTheSubquery() {
            References references = refs("SELECT (SELECT COUNT(*) FROM child s "
                    + "WHERE s.pid = a.reg_dt) AS c FROM parent a");

            assertThat(signatures(references)).contains(Tuple.tuple("parent", "reg_dt"))
                    .doesNotContain(Tuple.tuple("a", "reg_dt"));
        }

        @Test
        @DisplayName("조상에서 CTE 로 해소되면 projection 참조라 빠진다")
        void resolvingToAnOuterCteIsExcluded() {
            References references = refs("WITH c AS (SELECT id FROM base_t) "
                    + "SELECT (SELECT COUNT(*) FROM child s WHERE s.pid = o.id) AS n FROM c o");

            assertThat(signatures(references))
                    .doesNotContain(Tuple.tuple("o", "id"), Tuple.tuple("c", "id"));
            assertThat(references.tables()).containsExactly("base_t", "child");
        }
    }

    @Nested
    @DisplayName("소비 질의의 별칭 — 조각 안에 실체가 없는 한정자")
    class FreeQualifier {

        private static final Map<String, Object> MANIFEST = Map.of(
                "semantic_tables", List.of(
                        Map.of("name", "pay_master", "node_relation", Map.of("alias", "pay_master"),
                                "columns", List.of(Map.of("name", "pay_no", "column", "pay_no"))),
                        Map.of("name", "pay_detail", "node_relation", Map.of("alias", "pay_detail"),
                                "columns", List.of(Map.of("name", "pay_no", "column", "pay_no")))),
                "expressions", List.of());

        private static final String FRAGMENT = "SELECT SUM((SELECT COUNT(*) FROM pay_detail "
                + "WHERE pay_detail.pay_no = b.pay_no)) AS c FROM x_dummy_t";

        @Test
        @DisplayName("model 이 아닌 한정자는 강등된다 — 없는 테이블 이름이 참조에 오르지 않게")
        void unknownQualifierIsDowngraded() {
            References references = refs(FRAGMENT, MANIFEST);

            assertThat(signatures(references))
                    .contains(Tuple.tuple("pay_detail", "pay_no"), Tuple.tuple(null, "pay_no"))
                    .doesNotContain(Tuple.tuple("b", "pay_no"));
            assertThat(references.columns().stream()
                    .filter(column -> column.freeQualifier() != null)
                    .map(column -> Tuple.tuple(column.freeQualifier(), column.column())))
                    .containsExactly(Tuple.tuple("b", "pay_no"));
        }

        @Test
        @DisplayName("model 이름과 맞는 한정자는 그대로 둔다 — 카탈로그 검증 대상으로 남긴다")
        void tableNameQualifierStaysRaw() {
            References references = refs("SELECT SUM((SELECT COUNT(*) FROM pay_detail "
                    + "WHERE pay_detail.pay_no = pay_master.pay_no)) AS c FROM x_dummy_t", MANIFEST);

            assertThat(signatures(references)).contains(
                    Tuple.tuple("pay_master", "pay_no"), Tuple.tuple("pay_detail", "pay_no"));
        }

        @Test
        @DisplayName("대소문자만 다른 model 이름의 한정자도 그대로 둔다 — 강등되면 없는 column 이 거부를 피한다")
        void modelNameQualifierInOtherCaseStaysRaw() {
            References references = refs("SELECT SUM((SELECT COUNT(*) FROM pay_detail "
                    + "WHERE pay_detail.pay_no = PAY_MASTER.pay_no)) AS c FROM x_dummy_t", MANIFEST);

            assertThat(signatures(references)).contains(Tuple.tuple("PAY_MASTER", "pay_no"));
            assertThat(references.columns()).noneMatch(column -> column.freeQualifier() != null);
        }

        @Test
        @DisplayName("manifest 가 없으면 강등하지 않는다 — model 인지 판별할 근거가 없다")
        void withoutManifestNothingIsDowngraded() {
            assertThat(signatures(refs(FRAGMENT))).contains(Tuple.tuple("b", "pay_no"));
        }
    }

    @Nested
    @DisplayName("식 저작 — 큐비봇이 감싼 조각")
    class ExpressionAuthoring {

        /**
         * Purpose: incident — 2026-06 큐비봇 {@code editExpression}/{@code addExpression} 에서
         * 판매금액·계좌수·평균금리 3 지표를 콤마로 묶은 식이 단일 스칼라 래퍼에서 파싱에 실패했다.
         * 식은 "스칼라 하나" 가 아니라 임의의 SQL 조각이라, 저작기가 여러 projection 으로 감싼다.
         *
         * <p>참조가 <b>모든</b> projection 을 훑지 않으면 뒤쪽 지표의 컬럼이 카탈로그 대조를
         * 건너뛰어, 존재하지 않는 컬럼이 조용히 저장된다.
         */
        @Test
        @DisplayName("여러 projection 으로 감싼 식은 전 projection 의 컬럼이 다 참조다")
        void everyProjectionOfAWrappedExpressionIsChecked() {
            String wrapped = "SELECT "
                    + "SUM(CASE WHEN Deposit.dep_acco_stcd = '정상' THEN Deposit.acco_bal ELSE 0 END), "
                    + "COUNT(DISTINCT Deposit.acno), "
                    + "ROUND(SUM(Deposit.acco_bal * Deposit.aply_rt) "
                    + "/ NULLIF(SUM(Deposit.acco_bal), 0), 2) "
                    + "FROM x_dummy_t";

            assertThat(columnNames(refs(wrapped)))
                    .contains("dep_acco_stcd", "acco_bal", "acno", "aply_rt");
        }
    }

    @Nested
    @DisplayName("bare names")
    class BareNames {

        @Test
        @DisplayName("컬럼으로 읽히는 이름은 컬럼이지 bare name 이 아니다")
        void expressionNameInSelectIsAColumn() {
            assertThat(columnNames(refs("SELECT total_revenue FROM orders"))).contains("total_revenue");
        }

        @Test
        @DisplayName("테이블 이름·별칭·한정자는 bare name 이 아니다")
        void boundIdentifiersAreNotBareNames() {
            References references = refs("SELECT u.id FROM sales.users AS u");

            assertThat(references.bareNames())
                    .doesNotContain("users", "sales", "u", "id");
        }
    }

    @Nested
    @DisplayName("방언 의사 컬럼 — 컬럼 모양이지만 어느 테이블의 열도 아니다")
    class PseudoColumns {

        @Test
        @DisplayName("Oracle 의 ROWNUM·ROWID 는 참조가 아니다")
        void oracleRownumIsNotAReference() {
            References references = refs("SELECT id, ROWID FROM t WHERE ROWNUM <= 10", "oracle", null);

            assertThat(columnNames(references)).containsExactly("id");
        }

        @Test
        @DisplayName("계층 질의의 LEVEL·CONNECT_BY_ISLEAF 는 참조가 아니다")
        void hierarchyPseudoColumnsAreNotReferences() {
            References references = refs("SELECT id, LEVEL, CONNECT_BY_ISLEAF FROM emp"
                    + " START WITH mgr IS NULL CONNECT BY PRIOR id = mgr", "oracle", null);

            assertThat(columnNames(references)).containsExactlyInAnyOrder("id", "mgr");
        }

        @Test
        @DisplayName("인용하거나 한정한 이름은 그 이름의 진짜 컬럼이다")
        void quotedOrQualifiedNameIsARealColumn() {
            References references = refs("SELECT \"LEVEL\", t.rownum FROM t", "oracle", null);

            assertThat(columnNames(references)).containsExactlyInAnyOrder("LEVEL", "rownum");
        }

        @Test
        @DisplayName("의사 컬럼이 없는 방언에서는 같은 낱말이 평범한 컬럼이다")
        void otherDialectsReadTheWordAsAColumn() {
            References references = refs("SELECT level, rownum FROM t", "postgres", null);

            assertThat(columnNames(references)).containsExactlyInAnyOrder("level", "rownum");
        }

        @Test
        @DisplayName("CUBRID 도 ROWNUM·LEVEL 을 의사 컬럼으로 읽는다")
        void cubridReadsRownumAsPseudo() {
            References references = refs("SELECT id FROM t WHERE ROWNUM <= 5", "cubrid", null);

            assertThat(columnNames(references)).containsExactly("id");
        }
    }
}
