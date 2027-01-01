package com.daquv.quvi.service.sql.analyze;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 분석 한 번이 내는 것들과, <b>각 조각이 어느 트리를 보는가</b>.
 *
 * <p>기준 트리를 잘못 고르면 조용히 틀린다: 절 분해가 치환본을 보면 표에 물리 이름이 떠서
 * 호출자의 SL 라벨 조회가 키를 못 찾고, 비교 자리가 원문을 보면 조건 값 Masking 이 실행되지 않는 이름을
 * 짚는다. 둘 다 에러 없이 결과만 비어 버린다.
 *
 * Purpose: invariant — <b>원문 + 치환 목록 = 실행문</b>. 이 성질 덕에 실행문을 따로 보관하지
 * 않아도 원문에서 되돌려진다.
 *
 * Rule: QB-I2, QB-I6
 */
@DisplayName("SQL 분석 — 조립")
class SqlAnalyzerTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(Map.of(
                    "name", "거래뷰",
                    "node_relation", Map.of("alias", "TRX_BASE", "schema_name", "SALES"),
                    "columns", List.of(
                            Map.of("name", "은행명", "column", "BANK_NM"),
                            Map.of("name", "금액", "column", "AMT")))),
            "expressions", List.of());

    private static SqlAnalyzer.Analysis analyze(String sql, boolean rewrite) {
        return SqlAnalyzer.analyze(sql, "postgres", MANIFEST, rewrite);
    }

    @Nested
    @DisplayName("파싱")
    class Parsing {

        @Test
        @DisplayName("읽지 못한 SQL 은 사유와 함께 invalid 다")
        void unparseableIsInvalid() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT * FROM", true);

            assertThat(analysis.valid()).isFalse();
            assertThat(analysis.errors()).isNotEmpty();
            assertThat(SqlAnalyzer.toWire(analysis)).containsEntry("success", true);
        }

        @Test
        @DisplayName("EXCEPT·INTERSECT 도 has_union 이다 — 갈래가 갈리면 분해는 부분이다")
        void everySetOperationRaisesHasUnion() {
            for (String operator : List.of("UNION", "UNION ALL", "EXCEPT", "INTERSECT")) {
                SqlAnalyzer.Analysis analysis =
                        analyze("SELECT a FROM t " + operator + " SELECT b FROM u", false);

                assertThat(analysis.features()).as(operator).containsEntry("has_union", true);
                assertThat(analysis.clauseBreakdown()).as(operator).containsEntry("partial", true);
            }
        }

        @Test
        @DisplayName("EXISTS·NOT EXISTS 안의 SELECT 도 has_subquery 다 — 같은 조건을 IN (SELECT …) 로 쓴 것과 같이 분해는 부분이다")
        void existsRaisesHasSubquery() {
            for (String condition : List.of(
                    "EXISTS (SELECT 1 FROM r WHERE r.id = s.id AND r.kind = 'X')",
                    "NOT EXISTS (SELECT 1 FROM r WHERE r.id = s.id AND r.kind = 'X')",
                    "s.id IN (SELECT r.id FROM r WHERE r.kind = 'X')")) {
                SqlAnalyzer.Analysis analysis =
                        analyze("SELECT s.id FROM s WHERE " + condition, false);

                assertThat(analysis.features()).as(condition).containsEntry("has_subquery", true);
                assertThat(analysis.clauseBreakdown()).as(condition).containsEntry("partial", true);
            }
        }

        @Test
        @DisplayName("문법 특징이 함께 나온다")
        void featuresAreReported() {
            SqlAnalyzer.Analysis analysis = analyze("WITH c AS (SELECT 1 AS x) SELECT x FROM c "
                    + "UNION SELECT y FROM (SELECT 2 AS y) s", false);

            assertThat(analysis.features())
                    .containsEntry("has_cte", true)
                    .containsEntry("has_union", true)
                    .containsEntry("has_subquery", true)
                    .containsEntry("has_window_function", false);
        }
    }

    @Nested
    @DisplayName("SL 치환")
    class SemanticSubstitution {

        private static final String SQL = "SELECT 은행명, SUM(금액) FROM 거래뷰 GROUP BY 은행명";

        @Test
        @DisplayName("model 과 element 치환이 보고된다")
        void tableAndColumnAreReported() {
            SqlAnalyzer.Analysis analysis = analyze(SQL, true);

            assertThat(analysis.appliedRewrites())
                    .filteredOn(rule -> "TABLE".equals(rule.kind()))
                    .extracting(SemanticRewrite.Applied::from, SemanticRewrite.Applied::to)
                    .containsExactly(Tuple.tuple("거래뷰", "SALES.TRX_BASE"));
            assertThat(analysis.appliedRewrites())
                    .filteredOn(rule -> "COLUMN".equals(rule.kind()))
                    .extracting(SemanticRewrite.Applied::from, SemanticRewrite.Applied::to)
                    .containsExactlyInAnyOrder(
                            Tuple.tuple("은행명", "BANK_NM"), Tuple.tuple("금액", "AMT"));
        }

        @Test
        @DisplayName("`from` 은 원문에 그대로 있다 — 소비자가 그 자리에 표시할 수 있게")
        void anchorsSurviveInTheSource() {
            SqlAnalyzer.Analysis analysis = analyze(SQL, true);

            assertThat(analysis.appliedRewrites()).isNotEmpty();
            for (SemanticRewrite.Applied rule : analysis.appliedRewrites()) {
                assertThat(SQL).contains(rule.from());
            }
        }

        @Test
        @DisplayName("element 는 어느 model 로 매칭했는지 함께 낸다")
        void columnReportsTheMatchedTable() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT 은행명 FROM 거래뷰", true);

            assertThat(analysis.appliedRewrites())
                    .filteredOn(rule -> "COLUMN".equals(rule.kind()))
                    .extracting(SemanticRewrite.Applied::target).containsExactly("거래뷰");
        }

        @Test
        @DisplayName("이미 schema 를 붙인 물리 이름이면 아무 것도 보고하지 않는다 — 바뀐 것만 담는 목록이다")
        void noOpReportsNothing() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT BANK_NM FROM SALES.TRX_BASE", true);

            assertThat(analysis.appliedRewrites()).isEmpty();
            assertThat(analysis.rewrittenSql()).isNull();
        }

        @Test
        @DisplayName("치환을 끄면 노출도 없다 — 참조만 보는 호출자는 전개를 끄고 부른다")
        void disabledRewriteReportsNothing() {
            SqlAnalyzer.Analysis analysis = analyze("SELECT 은행명 FROM 거래뷰", false);

            assertThat(analysis.appliedRewrites()).isEmpty();
            assertThat(analysis.rewrittenSql()).isNull();
        }

        @Test
        @DisplayName("원문 + 목록 = 실행문")
        void replayingTheListReproducesTheExecutedSql() {
            SqlAnalyzer.Analysis analysis = analyze(SQL, true);

            List<SemanticRewrite.Applied> ordered = new ArrayList<>(analysis.appliedRewrites());
            // 긴 이름부터 — 짧은 이름이 긴 이름의 일부일 수 있다.
            ordered.sort(Comparator.comparingInt((SemanticRewrite.Applied rule) -> rule.from().length()).reversed());
            String replayed = SQL;
            for (SemanticRewrite.Applied rule : ordered) {
                replayed = replayed.replace(rule.from(), rule.to());
            }

            // 결과 헤더를 지키려고 단 별칭은 원문이 쓴 이름을 되풀이할 뿐이라 목록에 없다.
            assertThat(analysis.rewrittenSql().replace(" AS 은행명", "")).isEqualTo(replayed);
        }

        @Test
        @DisplayName("치환한 이름 밖은 글자 하나 안 바뀐다 — 주석·서식 포함")
        void everythingElseSurvivesByteForByte() {
            String sql = """
                    SELECT  은행명,  /* 유지 */
                            SUM(금액)   AS 합계
                    FROM    거래뷰      -- 꼬리
                    GROUP BY 은행명""";

            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, "postgres", MANIFEST, true);

            assertThat(analysis.rewrittenSql())
                    .contains("/* 유지 */").contains("-- 꼬리").contains("AS 합계")
                    .contains("SALES.TRX_BASE").doesNotContain("거래뷰");
            assertThat(analysis.rewrittenSql().lines().count()).isEqualTo(sql.lines().count());
        }
    }

    @Nested
    @DisplayName("database 접두")
    class DatabasePrefix {

        private static final Map<String, Object> QUALIFIED = Map.of(
                "semantic_tables", List.of(Map.of(
                        "name", "거래뷰",
                        "node_relation", Map.of("alias", "TRX_BASE", "schema_name", "SALES", "database", "DW"),
                        "columns", List.of())),
                "expressions", List.of());

        @Test
        @DisplayName("schema 가 이미 적힌 테이블이면 database 는 schema 앞에 붙는다 — 이름 앞에 넣으면 schema.database.table 로 뒤집힌다")
        void databaseGoesBeforeAWrittenSchema() {
            String sql = "SELECT * FROM SALES.TRX_BASE";

            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, "postgres", QUALIFIED, true);

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT * FROM DW.SALES.TRX_BASE");
            assertThat(analysis.appliedRewrites())
                    .extracting(SemanticRewrite.Applied::from, SemanticRewrite.Applied::to)
                    .containsExactly(Tuple.tuple("SALES.TRX_BASE", "DW.SALES.TRX_BASE"));
            assertThat(sql.replace("SALES.TRX_BASE", "DW.SALES.TRX_BASE")).isEqualTo(analysis.rewrittenSql());
        }

        @Test
        @DisplayName("schema 가 없으면 database·schema 가 차례로 이름 앞에 붙는다")
        void bareNameGetsBothPrefixes() {
            SqlAnalyzer.Analysis analysis =
                    SqlAnalyzer.analyze("SELECT * FROM 거래뷰", "postgres", QUALIFIED, true);

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT * FROM DW.SALES.TRX_BASE");
        }

        @Test
        @DisplayName("BigQuery 도 database 가 schema 앞에 붙는다")
        void bigQueryPutsTheProjectBeforeAWrittenDataset() {
            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(
                    "SELECT * FROM SALES.TRX_BASE", "bigquery", QUALIFIED, true);

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT * FROM `DW`.SALES.`TRX_BASE`");
        }

        /**
         * 백틱 하나에 든 경로는 이름의 원문 자리가 토큰 전체다 — 이름만 갈아 끼우면 앞 칸이 사라지고, 접두를 끼울 schema
         * 자리도 토큰 안이라 따로 없다. 그래서 토큰을 통째로 다시 쓴다.
         */
        @Test
        @DisplayName("BigQuery 백틱 경로는 토큰 하나로 다시 쓴다 — 앞 칸을 잃지 않고 접두도 토큰 안에 든다")
        void bigQueryPathTokenIsRewrittenWhole() {
            String sql = "SELECT * FROM `SALES.TRX_BASE` t";

            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(sql, "bigquery", QUALIFIED, true);

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT * FROM `DW.SALES.TRX_BASE` t");
            assertThat(analysis.appliedRewrites())
                    .extracting(SemanticRewrite.Applied::from, SemanticRewrite.Applied::to)
                    .containsExactly(Tuple.tuple("`SALES.TRX_BASE`", "`DW.SALES.TRX_BASE`"));
            assertThat(sql.replace("`SALES.TRX_BASE`", "`DW.SALES.TRX_BASE`")).isEqualTo(analysis.rewrittenSql());
        }

        @Test
        @DisplayName("BigQuery 백틱 경로에 쓴 model 이름도 물리 이름으로 바뀐다")
        void bigQueryPathTokenWithTableName() {
            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(
                    "SELECT 금액 FROM `DW.SALES.거래뷰`", "bigquery", QUALIFIED_WITH_ELEMENT, true);

            assertThat(analysis.rewrittenSql()).isEqualTo("SELECT AMT AS 금액 FROM `DW.SALES.TRX_BASE`");
        }

        private static final Map<String, Object> QUALIFIED_WITH_ELEMENT = Map.of(
                "semantic_tables", List.of(Map.of(
                        "name", "거래뷰",
                        "node_relation", Map.of("alias", "TRX_BASE", "schema_name", "SALES", "database", "DW"),
                        "columns", List.of(Map.of("name", "금액", "column", "AMT")))),
                "expressions", List.of());
    }

    @Nested
    @DisplayName("어느 트리를 보는가")
    class WhichTree {

        private static final String SQL = "SELECT 은행명 FROM 거래뷰 WHERE 은행명 = '090'";

        @Test
        @DisplayName("비교 자리는 실행될 문장을 본다 — 조건 값 Masking 이 실행되는 이름을 짚어야 한다")
        void comparisonSitesSeeTheExecutableStatement() {
            SqlAnalyzer.Analysis analysis = analyze(SQL, true);

            assertThat(analysis.comparisonSites()).hasSize(1);
            assertThat(analysis.comparisonSites().get(0).column().column()).isEqualTo("BANK_NM");
            assertThat(analysis.comparisonSites().get(0).column().table()).isEqualTo("TRX_BASE");
        }

        @Test
        @DisplayName("절 분해는 원문을 본다 — 호출자의 SL 라벨 조회와 키가 맞아야 한다")
        void clauseBreakdownSeesTheSource() {
            SqlAnalyzer.Analysis analysis = analyze(SQL, true);

            assertThat(analysis.clauseBreakdown().get("metrics").toString()).contains("은행명");
            assertThat(analysis.clauseBreakdown().get("filters").toString())
                    .contains("은행명").doesNotContain("BANK_NM");
        }

        @Test
        @DisplayName("참조도 원문 기준이다")
        void referencesSeeTheSource() {
            SqlAnalyzer.Analysis analysis = analyze(SQL, true);

            assertThat(analysis.references().tables()).containsExactly("거래뷰");
        }
    }

    @Nested
    @DisplayName("wire 모양")
    class Wire {

        @Test
        @DisplayName("소비자가 읽는 키가 모두 있다")
        void keysConsumersRead() {
            Map<String, Object> wire = SqlAnalyzer.toWire(
                    analyze("SELECT 은행명 FROM 거래뷰 WHERE 은행명 = '090'", true));

            assertThat(wire).containsKeys("success", "parse", "references", "features",
                    "rewritten_sql", "applied_rewrites", "comparison_sites",
                    "select_alias_trace", "clause_breakdown");
            assertThat(((Map<?, ?>) wire.get("references")).keySet().toString())
                    .contains("columns").contains("tables").contains("bare_names");
        }

        @Test
        @DisplayName("한정자가 강등된 컬럼은 free_qualifier 를 달고 나간다")
        void freeQualifierRidesAlong() {
            Map<String, Object> wire = SqlAnalyzer.toWire(SqlAnalyzer.analyze(
                    "SELECT SUM((SELECT COUNT(*) FROM 거래뷰 WHERE 거래뷰.은행명 = b.k)) AS c "
                            + "FROM x_dummy_t", "postgres", MANIFEST, false));

            assertThat(((Map<?, ?>) wire.get("references")).get("columns").toString())
                    .contains("free_qualifier");
        }
    }
}
