package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityIndex;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.WlFingerprint;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 권고 판정 규칙 자체의 실행 가능한 명세.
 *
 * <p>diff harness({@code SimilarityConformanceTest})와 <b>역할이 다르다</b>. 저쪽은 "종전 구현과 같은
 * 값이 나오나" 를 코퍼스로 재는 것이고, 여기는 "왜 그 값이어야 하나" 를 규칙 단위로 잠근다.
 * 골든은 종전 구현이 사라지면 갱신할 수 없는 <b>박제</b>가 되지만 규칙은 계속 편집되므로, 둘 중
 * 하나만 남긴다면 남아야 할 것은 이쪽이다.
 *
 * <p>잠그는 주장 열하나:
 * <ul>
 *   <li>느린 이력이 없으면 판정은 최근접 유사도 <b>0.5 규칙</b>으로 수렴한다 — 이력이 없는 연결에서
 *       "안전한 것과 닮았나" 로 되돌아간다.</li>
 *   <li>어떤 빠른 이웃보다 가까운 <b>느린 쌍둥이</b>가 있으면 막는다.</li>
 *   <li>느린 행은 <b>이웃으로 나가지 않는다</b> — 화면이 그것을 "최근접 안전 대안" 으로 읽는다.</li>
 *   <li><b>veto</b>: 질의가 비교 컬럼을 함수로 감쌌는데 빠른 쌍둥이는 안 그랬으면 그 쌍둥이는 증거가 못 된다.</li>
 *   <li><b>discount</b>: 느린 행이 자기 느림의 원인을 질의가 안 가졌으면 그 느림은 증거가 못 된다.</li>
 *   <li><b>tie</b>: 질의 자신의 타임아웃 이력은 같은 모양의 다른 느린 이력에 가려지지 않는다 — 등록 순서와 무관하게 막는다.</li>
 *   <li>닮은 것이 없으면(&lt; 0.5) 3분 판정은 REVIEW 이고 이진 권고에서 BLOCK 으로 <b>접힌다</b>.</li>
 *   <li>pool 이 비면 <b>판정을 아예 싣지 않는다</b> — 게이트가 PASS 로 읽어 도입이 단조로워진다.</li>
 *   <li>읽히지 않는 질의는 빈 결과가 아니라 <b>실패</b>다(fail-closed).</li>
 *   <li>위험 서명을 못 읽은 질의도 빈 서명으로 판정하지 않고 <b>실패</b>다 — 빈 서명은 거부권을 피하고
 *       느린 증거를 전부 할인받아 PASS 로 흐른다.</li>
 *   <li>읽히지 않는 pool 항목은 <b>건너뛸 뿐</b> 적재를 죽이지 않는다.</li>
 * </ul>
 *
 * Rule: YJ-A12
 */
@DisplayName("wlknn 권고 판정 규칙")
class WlKnnJudgementTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private static final int K = 10;

    private final WlKnnBackend wlknn = new WlKnnBackend();

    // 종전 구현의 테스트가 쓰던 것과 같은 합성 SQL — 같은 규칙을 밟게 하려면 입력이 같아야 한다.
    private static final SafePoolEntry FAST_SCAN =
            new SafePoolEntry(1L, "SELECT o.id FROM orders o WHERE o.status = 'P'");
    private static final SafePoolEntry FAST_JOIN = new SafePoolEntry(2L,
            "SELECT COUNT(DISTINCT u.a) FROM users u JOIN logs l ON u.id = l.uid GROUP BY u.b");
    private static final SafePoolEntry FAST_COUNT = new SafePoolEntry(3L,
            "SELECT COUNT(*) FROM orders o WHERE o.status = 'P'", 120L, false);
    private static final SafePoolEntry SLOW_COUNT_TWIN = new SafePoolEntry(4L,
            "SELECT COUNT(*) FROM orders o WHERE o.status = 'P' AND o.region = 'K'", 25_000L, true);
    private static final SafePoolEntry FAST_CUST =
            new SafePoolEntry(5L, "SELECT c.id, c.name FROM customers c WHERE c.region = 'A'");
    private static final SafePoolEntry SLOW_CUST_CORR = new SafePoolEntry(6L,
            "SELECT c.id, c.name FROM customers c WHERE c.region = 'A' "
                    + "AND EXISTS (SELECT 1 FROM orders o WHERE o.cust_id = c.id AND o.amt > 5)",
            25_000L, true);

    private SimilarityResult judge(List<SafePoolEntry> pool, String sql) {
        return wlknn.judge(wlknn.build(pool, POSTGRES), sql, K);
    }

    private static List<Long> neighborIds(SimilarityResult result) {
        return result.neighbors().stream().map(Neighbor::sqlId).toList();
    }

    @Nested
    @DisplayName("느린 이력이 없을 때")
    class FastOnly {

        /**
         * ⚠️ 실측 이력이 하나도 없는 연결이 대부분의 시작 상태다 — 여기서 판정이 "안전한 것과 닮았나"
         * 로 수렴하지 않으면 pool 이 쌓이기 전 트래픽이 통째로 막히거나 통째로 열린다.
         */
        @Test
        @DisplayName("이웃은 빠짐없이 점수 내림차순이고, 판정은 0.5 규칙이다")
        void neighboursAreCompleteAndTheHalfRuleDecides() {
            List<SafePoolEntry> pool = List.of(FAST_SCAN, FAST_JOIN, FAST_COUNT);
            SimilarityIndex knnIndex = wlknn.build(pool, POSTGRES);

            record Case(String sql, String expected) {
            }
            for (Case each : List.of(
                    new Case("SELECT o.id FROM orders o WHERE o.status = 'X'", "PASS"),
                    new Case("SELECT a.x, b.y FROM alpha a JOIN beta b ON a.k = b.k WHERE b.z = 1",
                            "BLOCK"))) {

                SimilarityResult knn = wlknn.judge(knnIndex, each.sql(), K);

                assertThat(neighborIds(knn))
                        .as("빠른 이력은 전부 대안 후보다: %s", each.sql())
                        .containsExactlyInAnyOrder(FAST_SCAN.sqlId(), FAST_JOIN.sqlId(), FAST_COUNT.sqlId());
                assertThat(knn.neighbors()).extracting(Neighbor::score)
                        .isSortedAccordingTo(java.util.Comparator.reverseOrder());
                assertThat(knn.top().score() >= 0.5 ? "PASS" : "BLOCK").isEqualTo(each.expected());
                assertThat(knn.verdict()).isEqualTo(each.expected());
                // 닮은 것이 없으면 3분 판정은 REVIEW 이고, 이진 프로파일이 그것을 BLOCK 으로 접는다.
                assertThat(knn.verdict3()).isEqualTo("BLOCK".equals(each.expected()) ? "REVIEW" : "PASS");
                assertThat(knn.evidence().v1())
                        .as("거르개가 아무것도 안 움직였으므로 v1 이 곧 3분 판정이다")
                        .isEqualTo(knn.verdict3());
            }
        }
    }

    @Nested
    @DisplayName("느린 쌍둥이가 있을 때")
    class SlowTwin {

        @Test
        @DisplayName("어떤 빠른 이웃보다 가까우면 막고, 그 느린 행은 이웃으로 나가지 않는다")
        void blocksAndIsNeverOfferedAsSafe() {
            SimilarityResult result = judge(List.of(FAST_COUNT, SLOW_COUNT_TWIN),
                    "SELECT COUNT(*) FROM orders o WHERE o.status = 'X' AND o.region = 'Z'");

            assertThat(result.verdict()).isEqualTo("BLOCK");
            assertThat(result.verdict3()).isEqualTo("BLOCK");
            assertThat(result.evidence().bestSlowId()).isEqualTo(SLOW_COUNT_TWIN.sqlId());
            assertThat(result.evidence().bestSlowSim())
                    .as("느린 쪽이 더 가깝지 않으면 막을 근거가 없다")
                    .isGreaterThan(result.evidence().bestFastSim());
            assertThat(neighborIds(result))
                    .as("느린 행이 '최근접 안전 대안' 자리에 나갔다")
                    .containsExactly(FAST_COUNT.sqlId());
        }
    }

    @Nested
    @DisplayName("증거 거르개")
    class EvidenceFilters {

        /**
         * 빠른 쌍둥이가 "이 모양은 빨랐다" 의 증거가 되려면 <b>질의와 같은 모양</b>이어야 한다.
         * 질의만 컬럼을 함수로 감쌌으면 인덱스를 못 타므로 그 이력은 이 질의를 보증하지 못한다.
         */
        @Test
        @DisplayName("veto — 질의가 비교 컬럼을 함수로 감쌌으면 그 빠른 쌍둥이는 증거가 못 된다")
        void vetoSilencesAFastTwinTheQueryOutBreaks() {
            for (String sql : List.of(
                    "SELECT o.id FROM orders o WHERE SUBSTR(o.status, 1, 1) = 'P'",
                    "SELECT o.id FROM orders o WHERE +o.status = 'P'")) {

                SimilarityResult result = judge(List.of(FAST_SCAN), sql);

                assertThat(result.evidence().vetoed()).as(sql).contains(FAST_SCAN.sqlId());
                assertThat(result.verdict()).as(sql).isNotEqualTo("PASS");
                assertThat(result.verdict3()).as(sql).isNotEqualTo("PASS");
                assertThat(result.evidence().rule()).as(sql).isEqualTo("veto");
                assertThat(result.evidence().v1())
                        .as("거르개가 없었으면 통과했을 질의여야 veto 가 무언가를 한 것이다: %s", sql)
                        .isEqualTo("PASS");
            }
        }

        /**
         * 반대 방향 — 느린 행이 자기 느림의 원인(상관 서브질의)을 갖고 질의는 안 가졌으면,
         * 그 느림은 이 질의에 대한 증거가 아니다.
         */
        @Test
        @DisplayName("discount — 느린 이웃의 위험을 질의가 안 가졌고 빠른 쌍둥이가 충분히 가까우면 통과한다")
        void discountSilencesASlowNeighborWhoseRiskIsAbsent() {
            SimilarityResult result = judge(List.of(FAST_CUST, SLOW_CUST_CORR),
                    "SELECT c.id, c.name FROM customers c WHERE c.region = 'B'");

            assertThat(result.evidence().discounted()).contains(SLOW_CUST_CORR.sqlId());
            assertThat(result.verdict()).isEqualTo("PASS");
            assertThat(result.evidence().bestFastSim()).isGreaterThanOrEqualTo(0.9);
            assertThat(result.evidence().signature())
                    .as("질의가 위험 축을 하나도 안 가져야 discount 가 성립한다")
                    .isEmpty();
        }
    }

    @Nested
    @DisplayName("빠른 이력과 느린 이력이 같은 유사도일 때")
    class Tie {

        private static final String TIED_SQL =
                "SELECT o.id FROM orders o WHERE SUBSTR(o.status, 1, 1) = 'P' AND o.memo LIKE '%s'";
        private static final String QUERY = TIED_SQL.formatted("K%");

        // 리터럴만 달라 지문이 모두 같다 — 위험 서명은 선행 와일드카드를 가진 쪽만 다르다.
        private static final SafePoolEntry FAST = new SafePoolEntry(11L, TIED_SQL.formatted("A%"), 120L, false);
        private static final SafePoolEntry SLOW_WILDCARD =
                new SafePoolEntry(12L, TIED_SQL.formatted("%A%"), 25_000L, true);
        private static final SafePoolEntry SLOW_SAME_SQL = new SafePoolEntry(13L, QUERY, 25_000L, true);

        @Test
        @DisplayName("느린 이력의 위험이 질의에 없으면 통과한다")
        void passesWhenOnlyTheSlowItemCarriesTheRisk() {
            SimilarityResult result = judge(List.of(FAST, SLOW_WILDCARD), QUERY);

            assertThat(result.verdict()).isEqualTo("PASS");
            assertThat(result.evidence().rule()).isEqualTo("tie");
        }

        @Test
        @DisplayName("질의 자신이 느렸던 이력이 있으면 느린 이력의 등록 순서와 무관하게 막는다")
        void ownTimeoutBlocksInEitherOrder() {
            for (List<SafePoolEntry> pool : List.of(
                    List.of(FAST, SLOW_WILDCARD, SLOW_SAME_SQL),
                    List.of(FAST, SLOW_SAME_SQL, SLOW_WILDCARD))) {

                SimilarityResult result = judge(pool, QUERY);

                assertThat(result.verdict()).as("%s", pool).isEqualTo("BLOCK");
                assertThat(result.evidence().bestSlowId()).as("%s", pool).isEqualTo(SLOW_SAME_SQL.sqlId());
            }
        }
    }

    @Nested
    @DisplayName("판정을 실을 수 없을 때")
    class NoBasis {

        @Test
        @DisplayName("닮은 것이 없으면 REVIEW 이고, 이진 권고에서 BLOCK 으로 접힌다")
        void unfamiliarQueryIsReviewFoldedIntoBlock() {
            SimilarityResult result = judge(List.of(FAST_COUNT),
                    "SELECT a.x, b.y, g.v FROM alpha a JOIN beta b ON a.k = b.k "
                            + "JOIN gamma g ON g.j = b.j WHERE g.flag = 1 ORDER BY a.x");

            assertThat(result.evidence().bestFastSim()).isLessThan(0.5);
            assertThat(result.verdict3()).isEqualTo("REVIEW");
            assertThat(result.verdict()).isEqualTo("BLOCK");
        }

        /**
         * ⚠️ 여기서 판정을 지어내면 <b>도입이 단조롭지 않게 된다</b> — pool 을 아직 못 받은 연결이
         * 갑자기 막히기 시작한다. 판정 없음은 게이트에서 PASS 로 읽힌다.
         */
        @Test
        @DisplayName("pool 이 비면 판정을 아예 싣지 않는다")
        void emptyPoolCarriesNoVerdict() {
            SimilarityResult result = judge(List.of(), "SELECT o.id FROM orders o WHERE o.status = 'X'");

            assertThat(result.neighbors()).isEmpty();
            assertThat(result.hasVerdict()).isFalse();
            assertThat(result.verdict()).isNull();
            assertThat(result.verdict3()).isNull();
            assertThat(result.evidence()).isNull();
        }
    }

    @Nested
    @DisplayName("읽히지 않는 입력")
    class Unreadable {

        @Test
        @DisplayName("질의가 안 읽히면 빈 결과가 아니라 실패다 — 게이트가 fail-closed 로 귀결한다")
        void unparseableQueryRaisesInsteadOfAnsweringEmpty() {
            SimilarityIndex index = wlknn.build(List.of(FAST_SCAN), POSTGRES);

            assertThatThrownBy(() -> wlknn.judge(index, "SELECT FROM WHERE )(", K))
                    .isInstanceOf(SqlNotFingerprintableException.class);
        }

        @Test
        @DisplayName("질의의 위험 서명을 못 읽으면 빈 서명으로 판정하지 않고 실패다")
        void unreadableQueryRiskRaisesInsteadOfJudgingWithEmptySignature() {
            Expression tree = WlFingerprint.parse(FAST_SCAN.physicalSql(), POSTGRES);
            // 순회를 터뜨리는 SQL 이 코퍼스에 없어 특징을 비워 같은 실패를 만든다.
            SqlFeatures.Features broken = new SqlFeatures.Features(null, null, Set.of(), Set.of(), Set.of());
            Breakers.Risk risk = Breakers.of(tree, broken);

            assertThat(Breakers.signature(risk))
                    .as("pool 항목으로는 등급 0 으로 실린다")
                    .isEmpty();
            assertThatThrownBy(() -> GateRules.requireRead(risk))
                    .as("질의로는 빈 서명이 거부권을 피하고 느린 증거를 전부 할인받으므로 실패로 올린다")
                    .isInstanceOf(SqlNotFingerprintableException.class)
                    .hasCauseInstanceOf(NullPointerException.class);
        }

        @Test
        @DisplayName("pool 항목이 안 읽히면 건너뛸 뿐 적재를 죽이지 않는다")
        void unindexablePoolEntryIsSkippedNotFatal() {
            SimilarityIndex index = wlknn.build(
                    List.of(FAST_SCAN, new SafePoolEntry(9L, "SELECT FROM WHERE )(")), POSTGRES);

            assertThat(index.size())
                    .as("한 항목이 안 읽힌다고 pool 전체를 버리면 그 연결의 게이트가 통째로 눈이 먼다")
                    .isEqualTo(1);
        }
    }

    @Test
    @DisplayName("model_version 은 자기 이름을 댄다 — 점수 눈금이 이 값에 묶인다")
    void modelVersionNamesWlknn() {
        assertThat(wlknn.version()).contains("wlknn");
    }
}
