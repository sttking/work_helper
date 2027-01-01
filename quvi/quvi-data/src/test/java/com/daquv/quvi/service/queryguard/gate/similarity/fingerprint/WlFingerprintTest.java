package com.daquv.quvi.service.queryguard.gate.similarity.fingerprint;

import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityBackend;
import com.daquv.quvi.service.queryguard.gate.similarity.wlknn.WlKnnBackend;
import com.daquv.quvi.sqlast.dialect.Dialect;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Purpose: invariant — 지문이 <b>무엇을 보고 무엇을 안 보는가</b>. 판정 규칙이 아니라 그 규칙이
 * 먹는 표현 자체의 성질이다.
 *
 * <p><b>왜 골든 하네스가 있는데 이것도 필요한가</b>: {@code SimilarityConformanceTest} 의 정답지는
 * 종전 파이썬 구현이 낸 값이고 그 구현은 이제 없다 — 다시 만들 수 없는 <b>박제</b>다. 라벨 어휘 개선처럼 정답지를 의도적으로 갈아야 하는 변경이 오면 그 순간 하네스는 잴 것을
 * 잃는다. 그때 남는 그물이 여기다. 그래서 여기에는 <b>글자가 아니라 성질</b>만 적는다.
 *
 * Rule: YJ-A14
 */
@DisplayName("지문 — 무엇을 보고 무엇을 안 보나")
class WlFingerprintTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private static double similarity(String left, String right) {
        return Cosine.of(WlFingerprint.of(left, POSTGRES), WlFingerprint.of(right, POSTGRES));
    }

    @Nested
    @DisplayName("표현이 보는 것")
    class WhatItSees {

        /**
         * 상수 하나만 다른 질의들이 흩어지면 pool 이 쓸모없어진다 — 같은 모양이 매번 새 질의로
         * 보인다. (반대로 <b>리터럴이 곧 비용</b>인 경우 — 같은 모양에 스캔량만 다른 질의 — 는
         * 이 표현이 볼 수 없는, 알려진 빈 자리다.)
         */
        @Test
        @DisplayName("리터럴 값은 표현을 안 움직인다 — 갈래(수·문자)만 본다")
        void literalValueDoesNotMoveTheRepresentation() {
            assertThat(WlFingerprint.histogram(WlFingerprint.parse("SELECT x FROM t WHERE id = 7", POSTGRES)))
                    .isEqualTo(WlFingerprint.histogram(WlFingerprint.parse("SELECT x FROM t WHERE id = 42", POSTGRES)));
            assertThat(similarity("SELECT x FROM t WHERE id = 7", "SELECT x FROM t WHERE id = 42"))
                    .isCloseTo(1.0, within(1e-12));
        }

        @Test
        @DisplayName("어느 표를 읽는지는 표현을 움직인다 — 스캔 비용의 일차 동인이다")
        void tableNameMovesTheRepresentation() {
            assertThat(WlFingerprint.histogram(WlFingerprint.parse("SELECT x FROM small_t WHERE id = 7", POSTGRES)))
                    .isNotEqualTo(WlFingerprint.histogram(WlFingerprint.parse("SELECT x FROM huge_fact WHERE id = 7", POSTGRES)));
            assertThat(similarity("SELECT x FROM small_t WHERE id = 7",
                    "SELECT x FROM huge_fact WHERE id = 7")).isLessThan(1.0);
        }

        @Test
        @DisplayName("DISTINCT 하나가 유사도를 1.0 밑으로 내린다 — 그래도 남남보다는 가깝다")
        void oneDistinctLowersSimilarity() {
            double distinct = similarity("SELECT COUNT(g.a) FROM u g",
                    "SELECT COUNT(DISTINCT g.a) FROM u g");
            double unrelated = similarity("SELECT COUNT(g.a) FROM u g", "SELECT z FROM other");

            assertThat(distinct).isLessThan(1.0);
            assertThat(distinct)
                    .as("구조 한 겹 차이가 무관한 질의보다 멀어지면 이웃 순위가 뒤집힌다")
                    .isGreaterThan(unrelated);
        }
    }

    @Nested
    @DisplayName("판정 입력은 물리 SQL 하나다")
    class PhysicalSqlIsTheWholeInput {

        /**
         * ⚠️ 같은 SQL 이 배포마다 다른 점수를 내기 시작하면 연결별 임계가 의미를 잃는다 —
         * 계획·신호 축을 걷어낸 이유가 그것이다. 실측 메타데이터는 <b>계급 배정</b>
         * 에만 쓰이고 <b>점수</b>에는 닿지 않아야 한다.
         */
        @Test
        @DisplayName("pool 항목의 실측 메타데이터는 점수를 안 움직인다")
        void measurementMetadataDoesNotMoveTheScore() {
            SimilarityBackend backend = new WlKnnBackend();
            String sql = "SELECT o.id FROM orders o WHERE o.status = 'P'";
            String query = "SELECT o.id FROM orders o WHERE o.status = 'X'";

            double bare = backend.judge(backend.build(List.of(new SafePoolEntry(1L, sql)), POSTGRES), query, 1)
                    .top().score();
            double measured = backend.judge(
                    backend.build(List.of(new SafePoolEntry(1L, sql, 12_345L, false)), POSTGRES), query, 1)
                    .top().score();

            assertThat(measured).isEqualTo(bare);
        }
    }
}
