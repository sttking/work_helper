package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — expression body 가 gold SQL 안에 나타나는가. 이 판정이 곧
 * expression-evaluable 라벨이라, 틀리면 <b>라벨이 조용히 거짓이 된다</b> — 매칭이 넘치면 아무
 * 근거 없는 라벨이 붙고, 모자라면 라벨이 통째로 사라진다. 둘 다 에러 없이 일어난다.
 *
 * Purpose: incident (2026-08-04) — {@code SELECT body} 단일 wrapper 라 완전한 SELECT 를 본문으로
 * 가진 expression 이 파싱 실패로 후보에서 통째로 빠졌고, 실패가 debug 로그에만 남아 어디에도 안
 * 잡혔다. 증상은 eval 의 expression-evaluable 0 개.
 * 엔드포인트가 사라지면서 여기로 왔다.
 *
 * Rule: SLR-C6, SLR-C7
 */
@DisplayName("expression 매칭 — body 가 gold 안에 있는가")
class ExpressionMatcherTest {

    private static List<Long> matched(String body, String gold) {
        return matched(body, gold, "postgres");
    }

    private static List<Long> matched(String body, String gold, String dialect) {
        return ExpressionMatcher.match(gold, dialect, List.of(new ExpressionCandidate(7, body)))
                .matchedIds();
    }

    @Nested
    @DisplayName("body 형태 — expr 은 임의의 SQL 조각이다")
    class BodyShapes {

        @Test
        @DisplayName("완전한 SELECT body 는 그것을 인라인한 gold 와 붙는다")
        void fullSelectBodyMatchesGoldThatInlinesIt() {
            String body = "SELECT user_id FROM orders GROUP BY user_id ORDER BY SUM(amount) DESC LIMIT 10";
            assertThat(matched(body, "SELECT * FROM users WHERE id IN (" + body + ")"))
                    .containsExactly(7L);
        }

        @Test
        @DisplayName("body 의 /* */ 주석은 매칭에 영향이 없다 — 주석 있는 body 도 주석 없는 gold 와 붙는다")
        void commentsInBodyDoNotAffectMatching() {
            String body = "SELECT COUNT(*) FROM orders WHERE status = '01' /* 활성 주문 */";

            assertThat(matched(body, "SELECT COUNT(*) FROM orders WHERE status = '01'")).containsExactly(7L);
        }

        @Test
        @DisplayName("소스가 다르면 조각이 겹쳐도 붙지 않는다")
        void sourceGateRejectsUnrelatedGold() {
            assertThat(matched("SELECT COUNT(*) FROM orders WHERE status = '01'",
                    "SELECT COUNT(*) FROM unrelated_table")).isEmpty();
        }

        @Test
        @DisplayName("CTE body 는 이름이 아니라 정의로 비교된다")
        void cteIsComparedByDefinitionNotAlias() {
            String body = "WITH recent AS (SELECT id FROM t WHERE ts > 1) SELECT id FROM recent";

            assertThat(matched(body, body)).containsExactly(7L);
            assertThat(matched(body, "WITH recent AS (SELECT id FROM other_table) SELECT id FROM recent"))
                    .as("이름만 같고 정의가 다른 CTE 에 붙으면 안 된다").isEmpty();
        }

        @Test
        @DisplayName("FROM 없는 projection 목록은 조각으로 쪼갠다")
        void projectionListWithoutFromIsSplit() {
            assertThat(matched("SELECT a, b", "SELECT a, b FROM t")).containsExactly(7L);
        }

        @Test
        @DisplayName("JOIN 조각 body 가 붙는다 — 그리고 맨 컬럼으로 둔갑하지 않는다")
        void joinFragmentDoesNotDegradeIntoABareColumn() {
            String body = "LEFT JOIN warehouses ON orders.warehouse_id = warehouses.id";

            assertThat(matched(body, "SELECT 1 FROM orders " + body)).containsExactly(7L);
            // 파서는 관대해서 `SELECT LEFT JOIN t ON ...` 을 "LEFT 컬럼 + JOIN 절" 로 읽는다.
            // 파싱 성공만 보고 projection 을 뽑으면 조각이 `left` 컬럼 하나로 둔갑한다.
            assertThat(matched(body, "SELECT left FROM t")).isEmpty();
        }

        @Test
        @DisplayName("WHERE 로 시작하는 body 는 후보에 남고 술어 단위로 붙는다")
        void whereLedBodyMatchesByPredicates() {
            String body = "WHERE status = '01' AND deleted_at IS NULL";

            assertThat(ExpressionMatcher.match("SELECT a FROM t", "postgres",
                    List.of(new ExpressionCandidate(7, body))).skippedExpressionIds())
                    .as("저장 게이트가 받은 형태는 파싱 실패로 빠지지 않는다").isEmpty();
            assertThat(matched(body,
                    "SELECT a FROM t WHERE x > 1 AND deleted_at IS NULL AND status = '01'"))
                    .as("gold 가 조건을 덧붙여도 붙는다").containsExactly(7L);
            assertThat(matched(body, "SELECT a FROM t WHERE status = '99' AND deleted_at IS NULL"))
                    .isEmpty();
        }

        @Test
        @DisplayName("FROM 으로 시작하는 body 는 후보에 남고 소스와 ON 단위로 붙는다")
        void fromLedBodyMatchesAsStatement() {
            String body = "FROM orders o INNER JOIN pay p ON o.id = p.order_id";

            assertThat(ExpressionMatcher.match("SELECT a FROM t", "postgres",
                    List.of(new ExpressionCandidate(7, body))).skippedExpressionIds())
                    .as("저장 게이트가 받은 형태는 파싱 실패로 빠지지 않는다").isEmpty();
            assertThat(matched(body, "SELECT a.id, SUM(b.amt) FROM orders a JOIN pay b "
                    + "ON a.id = b.order_id WHERE a.status = '01' GROUP BY a.id")).containsExactly(7L);
            assertThat(matched(body, "SELECT a.id FROM orders a LEFT JOIN pay b ON a.id = b.order_id"))
                    .as("LEFT 와 INNER 는 행 집합이 다르다").isEmpty();
            assertThat(matched(body, "SELECT a.id FROM orders a JOIN pay b ON a.id = b.id")).isEmpty();
        }

        @Test
        @DisplayName("scalar·predicate 조각도 그대로 된다")
        void scalarAndPredicateBodies() {
            assertThat(matched("LEFT(name, 3)", "SELECT LEFT(name, 3) FROM t")).containsExactly(7L);
            assertThat(matched("status = '01' AND deleted_at IS NULL",
                    "SELECT a FROM t WHERE status = '01' AND deleted_at IS NULL")).containsExactly(7L);
        }
    }

    @Nested
    @DisplayName("문장형 body — 포함관계로 본다")
    class StatementContainment {

        private static final String BODY =
                "SELECT a.id, SUM(b.amt) FROM orders a INNER JOIN pay b ON a.id = b.order_id "
                        + "WHERE a.status = '01' GROUP BY a.id";

        @Test
        @DisplayName("gold 가 조건·정렬을 덧붙인 변형이면 매칭 — 이게 이 규칙의 목적이다")
        void goldMayAddConditions() {
            assertThat(matched(BODY,
                    "SELECT a.id, SUM(b.amt) FROM orders a INNER JOIN pay b ON a.id = b.order_id "
                            + "WHERE a.status = '01' AND a.dt = '20260101' GROUP BY a.id ORDER BY a.id"))
                    .containsExactly(7L);
        }

        @Test
        @DisplayName("소스가 gold 에 없으면 불일치")
        void sourcesAreAGate() {
            assertThat(matched(BODY, "SELECT a.id FROM orders a WHERE a.status = '01' GROUP BY a.id"))
                    .isEmpty();
        }

        @Test
        @DisplayName("expression 의 단위는 전부 있어야 한다 — 리터럴이 바뀌면 그 단위가 사라진다")
        void everyUnitMustBePresent() {
            assertThat(matched(BODY,
                    "SELECT a.id, SUM(b.amt) FROM orders a INNER JOIN pay b ON a.id = b.order_id "
                            + "WHERE a.status = '99' GROUP BY a.id")).isEmpty();
        }

        @Test
        @DisplayName("비교 단위가 없는 body 는 아무 gold 에나 붙지 않는다")
        void selectStarBodyMatchesNothing() {
            assertThat(matched("SELECT * FROM orders", "SELECT * FROM orders")).isEmpty();
            // 컬럼이 하나라도 있으면 정상 동작해야 한다(과잉 차단 방지).
            assertThat(matched("SELECT id FROM orders", "SELECT id FROM orders WHERE x = '1'"))
                    .containsExactly(7L);
        }
    }

    @Nested
    @DisplayName("정규화 — 저작 습관 차이는 접고 의미 차이는 남긴다")
    class Normalization {

        private static final String BODY =
                "SELECT a.id, SUM(b.amt) FROM orders a INNER JOIN pay b ON a.id = b.order_id "
                        + "WHERE a.status = '01' GROUP BY a.id";

        @Test
        @DisplayName("표기 차이는 흡수된다 — 접지 않으면 다른 손으로 썼다는 이유만으로 라벨이 사라진다")
        void surfaceFormDifferencesAreAbsorbed() {
            Map<String, String> variants = Map.of(
                    "테이블 별칭", "SELECT x.id, SUM(y.amt) FROM orders x INNER JOIN pay y "
                            + "ON x.id = y.order_id WHERE x.status = '01' GROUP BY x.id",
                    "스키마 접두", "SELECT a.id, SUM(b.amt) FROM ngek.orders a INNER JOIN ngek.pay b "
                            + "ON a.id = b.order_id WHERE a.status = '01' GROUP BY a.id",
                    "ON 좌우 반전", "SELECT a.id, SUM(b.amt) FROM orders a INNER JOIN pay b "
                            + "ON b.order_id = a.id WHERE a.status = '01' GROUP BY a.id",
                    "WHERE 좌우 반전", "SELECT a.id, SUM(b.amt) FROM orders a INNER JOIN pay b "
                            + "ON a.id = b.order_id WHERE '01' = a.status GROUP BY a.id",
                    "리터럴 따옴표", "SELECT a.id, SUM(b.amt) FROM orders a INNER JOIN pay b "
                            + "ON a.id = b.order_id WHERE a.status = 01 GROUP BY a.id",
                    "JOIN 키워드", "SELECT a.id, SUM(b.amt) FROM orders a JOIN pay b "
                            + "ON a.id = b.order_id WHERE a.status = '01' GROUP BY a.id",
                    "조인 순서", "SELECT a.id, SUM(b.amt) FROM pay b INNER JOIN orders a "
                            + "ON a.id = b.order_id WHERE a.status = '01' GROUP BY a.id");

            variants.forEach((label, gold) ->
                    assertThat(matched(BODY, gold)).as("%s 차이를 흡수하지 못했다", label)
                            .containsExactly(7L));
        }

        @Test
        @DisplayName("함수 동의어가 붙는다 — 접기는 비교할 때만 한다")
        void functionSynonymsMatch() {
            assertThat(matched("NVL(x, 0)", "SELECT COALESCE(x, 0) FROM t", "oracle"))
                    .containsExactly(7L);
            assertThat(matched("SUBSTR(x, 1, 2)", "SELECT SUBSTRING(x, 1, 2) FROM t", "oracle"))
                    .containsExactly(7L);
            assertThat(matched("DECODE(a, 1, 'Y', 'N')",
                    "SELECT CASE WHEN a = 1 THEN 'Y' ELSE 'N' END FROM t", "oracle"))
                    .containsExactly(7L);
        }

        @Test
        @DisplayName("의미 차이는 정규화를 넘어 살아남는다 — 여기가 깨지면 라벨이 거짓이 된다")
        void semanticDifferencesSurvive() {
            String inner = "SELECT a.id FROM orders a INNER JOIN pay b ON a.id = b.order_id";
            String left = "SELECT a.id FROM orders a LEFT JOIN pay b ON a.id = b.order_id";

            assertThat(matched(left, inner)).as("LEFT JOIN 이 INNER JOIN gold 에 붙었다").isEmpty();
            assertThat(matched(inner, left)).as("INNER JOIN 이 LEFT JOIN gold 에 붙었다").isEmpty();
            // 따옴표만 접히고 값 자체는 그대로 구분돼야 한다.
            assertThat(matched("status = '1'", "SELECT a FROM t WHERE status = '01'")).isEmpty();
            assertThat(matched("amt > 500", "SELECT a FROM t WHERE amt < 500")).isEmpty();
        }
    }

    @Nested
    @DisplayName("빠진 후보를 알린다 — \"매칭 0 건\" 을 데이터 부재로 오해하지 않게")
    class SkippedIds {

        @Test
        @DisplayName("파싱 안 되는 body 는 조용히 버리지 않고 id 를 돌려준다")
        void unparseableBodyIsReported() {
            ExpressionMatcher.MatchExpressionsResult result = ExpressionMatcher.match(
                    "SELECT SUM(amount) FROM t", "postgres",
                    List.of(new ExpressionCandidate(1, "SUM(amount)"),
                            new ExpressionCandidate(9, "@@@ not sql @@@")));

            assertThat(result.matchedIds()).containsExactly(1L);
            assertThat(result.skippedExpressionIds()).containsExactly(9L);
        }

        @Test
        @DisplayName("배치의 skipped 는 batch 단위다 — 후보를 배치가 공유하므로")
        void batchReportsSkippedAtBatchLevel() {
            MatchExpressionsBatchOutcome outcome = ExpressionMatcher.matchBatch(
                    List.of(new MatchExpressionsBatchItem(100, "SELECT SUM(amount) FROM t"),
                            new MatchExpressionsBatchItem(101, "SELECT name FROM t")),
                    "postgres",
                    List.of(new ExpressionCandidate(1, "SUM(amount)"),
                            new ExpressionCandidate(9, "@@@ not sql @@@")));

            assertThat(outcome.skippedExpressionIds()).containsExactly(9L);
            assertThat(outcome.results()).extracting(r -> r.matchedIds())
                    .containsExactly(List.of(1L), List.of());
        }
    }

    @Nested
    @DisplayName("배치")
    class Batch {

        @Test
        @DisplayName("item 마다 독립으로 판정한다")
        void itemsAreIndependent() {
            MatchExpressionsBatchOutcome outcome = ExpressionMatcher.matchBatch(
                    List.of(new MatchExpressionsBatchItem(1, "SELECT SUM(amount) FROM orders"),
                            new MatchExpressionsBatchItem(2, "SELECT name FROM users")),
                    "postgres",
                    List.of(new ExpressionCandidate(10, "SUM(amount)")));

            assertThat(outcome.results()).hasSize(2);
            assertThat(outcome.results().get(0).matchedIds()).containsExactly(10L);
            assertThat(outcome.results().get(1).matchedIds()).isEmpty();
        }

        @Test
        @DisplayName("한 item 의 gold 파싱 실패가 배치 전체를 깨지 않는다")
        void perItemParseErrorIsIsolated() {
            MatchExpressionsBatchOutcome outcome = ExpressionMatcher.matchBatch(
                    List.of(new MatchExpressionsBatchItem(1, "SELECT SUM(amount) FROM orders"),
                            new MatchExpressionsBatchItem(2, "SELECT * FROM")),
                    "postgres",
                    List.of(new ExpressionCandidate(10, "SUM(amount)")));

            assertThat(outcome.results().get(0).matchedIds()).containsExactly(10L);
            assertThat(outcome.results().get(0).error()).isNull();
            assertThat(outcome.results().get(1).error()).isNotNull();
            assertThat(outcome.results().get(1).matchedIds()).isEmpty();
        }

        @Test
        @DisplayName("빈 sql 은 에러가 아니라 매칭 0 건이다")
        void blankSqlIsNoMatchWithoutError() {
            MatchExpressionsBatchOutcome outcome = ExpressionMatcher.matchBatch(
                    List.of(new MatchExpressionsBatchItem(1, "   ")), "postgres",
                    List.of(new ExpressionCandidate(10, "SUM(amount)")));

            assertThat(outcome.results().get(0).matchedIds()).isEmpty();
            assertThat(outcome.results().get(0).error()).isNull();
        }

        @Test
        @DisplayName("gold 가 참조하는 테이블을 함께 싣는다 — 별칭·스키마 접두를 벗기고 정렬해서")
        void goldTablesRideAlong() {
            MatchExpressionsBatchOutcome outcome = ExpressionMatcher.matchBatch(
                    List.of(new MatchExpressionsBatchItem(1,
                            "SELECT 1 FROM ngek.zebra z JOIN alpha a ON z.id = a.id "
                                    + "WHERE z.k IN (SELECT k FROM mid)")),
                    "postgres", List.of());

            assertThat(outcome.results().get(0).tables()).containsExactly("alpha", "mid", "zebra");
        }

        @Test
        @DisplayName("CTE 이름은 gold 테이블이 아니다 — 같은 이름의 semantic table 이 있어도 gold 는 그것을 읽지 않는다")
        void cteNameIsNotAGoldTable() {
            MatchExpressionsBatchOutcome outcome = ExpressionMatcher.matchBatch(
                    List.of(new MatchExpressionsBatchItem(1,
                            "WITH sales AS (SELECT id, amt FROM orders) "
                                    + "SELECT s.id FROM sales s JOIN users u ON s.id = u.id")),
                    "postgres", List.of());

            assertThat(outcome.results().get(0).tables()).containsExactly("orders", "users");
        }

        @Test
        @DisplayName("빈 입력은 빈 결과다")
        void emptyInputs() {
            assertThat(ExpressionMatcher.matchBatch(List.of(), "postgres", List.of()).results())
                    .isEmpty();
            assertThat(ExpressionMatcher.matchBatch(
                    List.of(new MatchExpressionsBatchItem(1, "SELECT a FROM t")), "postgres", List.of())
                    .results().get(0).matchedIds()).isEmpty();
        }
    }
}
