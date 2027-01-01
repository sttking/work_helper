package com.daquv.quvi.service.queryguard.gate.similarity;

import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException;
import com.daquv.quvi.service.queryguard.gate.similarity.wlknn.WlKnnBackend;
import com.daquv.quvi.sqlast.dialect.Dialect;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 판정 백엔드가 <b>어느 것이든</b> 지켜야 하는 계약. 오늘 그 seam 을 채우는
 * 것은 wlknn 하나지만, 다음 모델은 이 계약을 만족하는 형태로 들어와야 게이트·프로브·하니스가
 * 그대로 선다.
 *
 * <p>규칙별 판정은 {@code WlKnnJudgementTest} 가, 배선·pool 수명은 {@code SimilarityServiceTest} 가
 * 잠근다. 여기 있는 것은 <b>둘 다에 걸리는 것</b>뿐이다.
 */
@DisplayName("판정 백엔드 공통 계약")
class SimilarityBackendContractTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private static final SafePoolEntry SCAN =
            new SafePoolEntry(7001L, "SELECT o.id FROM orders o WHERE o.status = 'P'");
    private static final SafePoolEntry JOIN = new SafePoolEntry(7002L,
            "SELECT COUNT(DISTINCT u.a) FROM users u JOIN logs l ON u.id = l.uid GROUP BY u.b");
    private static final String QUERY = "SELECT o.id FROM orders o WHERE o.status = 'X'";

    static Stream<SimilarityBackend> backends() {
        return Stream.of(new WlKnnBackend());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    @DisplayName("이웃은 점수 내림차순이고, 우리가 준 sql_id 를 그대로 들고 온다")
    void neighborsAreScoreDescendingAndCarryInputIds(SimilarityBackend backend) {
        List<Neighbor> neighbors =
                backend.judge(backend.build(List.of(SCAN, JOIN), POSTGRES), QUERY, 10).neighbors();

        assertThat(neighbors).extracting(Neighbor::sqlId)
                .as("모양이 같은 쪽이 먼저 와야 한다")
                .startsWith(SCAN.sqlId());
        assertThat(neighbors).extracting(Neighbor::score).isSortedAccordingTo(
                java.util.Comparator.<Double>reverseOrder());
        assertThat(neighbors).allSatisfy(neighbor -> {
            assertThat(neighbor.score()).isBetween(0.0, 1.0);
            assertThat(neighbor.safeSql()).isNotBlank();
        });
    }

    /**
     * {@code k <= 0} 을 죄는 것은 <b>이 층이 아니다</b> — 그 방어는 pool 을 들고 있는 seam
     * ({@code SimilarityService})에 있고 {@code SimilarityServiceTest} 가 잠근다. 여기서 재면 상류가
     * 어느 층에 무엇을 두었는지가 흐려진다.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    @DisplayName("k 가 결과 크기를 묶는다")
    void kBoundsResultSize(SimilarityBackend backend) {
        SimilarityIndex index = backend.build(List.of(SCAN, JOIN), POSTGRES);

        assertThat(backend.judge(index, QUERY, 1).neighbors()).hasSize(1);
        assertThat(backend.judge(index, QUERY, 10).neighbors()).hasSize(2);
    }

    /**
     * {@code modelVersion} 은 <b>백엔드의 이름</b>이지 pool 의 세대가 아니다. 점수 눈금이 이 값에
     * 묶여 있으므로, pool 이 바뀔 때마다 version 이 움직이면 승격 한 번에 눈금이 바뀐 것처럼 읽힌다.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    @DisplayName("pool 을 갈아도 model_version 은 안 움직인다")
    void replacingThePoolDoesNotMoveModelVersion(SimilarityBackend backend) {
        String before = backend.judge(backend.build(List.of(SCAN), POSTGRES), QUERY, 1).modelVersion();
        String after = backend.judge(backend.build(List.of(SCAN, JOIN), POSTGRES), QUERY, 1).modelVersion();

        assertThat(after).isEqualTo(before).isEqualTo(backend.version());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    @DisplayName("같은 SQL 은 1.0 이고, 지문은 호출마다 같다")
    void identicalSqlScoresOneAndFingerprintIsDeterministic(SimilarityBackend backend) {
        SimilarityIndex index = backend.build(List.of(SCAN), POSTGRES);

        double first = backend.judge(index, SCAN.physicalSql(), 1).top().score();
        double second = backend.judge(index, SCAN.physicalSql(), 1).top().score();

        assertThat(first).isEqualTo(1.0);
        assertThat(second)
                .as("같은 입력이 호출마다 다른 점수를 내면 판정이 재현되지 않는다")
                .isEqualTo(first);
    }

    /** 실측 이력이 하나도 없는 연결에서도 돌아야 한다 — 대부분의 연결이 그 상태로 시작한다. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    @DisplayName("실측 신호가 하나도 없어도 판정이 선다")
    void runsWithoutAnySignals(SimilarityBackend backend) {
        SimilarityResult result = backend.judge(backend.build(List.of(SCAN, JOIN), POSTGRES), QUERY, 5);

        assertThat(result.neighbors()).isNotEmpty();
        assertThat(result.modelVersion()).isEqualTo(backend.version());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    @DisplayName("읽히지 않는 질의는 빈 결과가 아니라 실패다")
    void unparseableQueryRaisesInsteadOfAnsweringEmpty(SimilarityBackend backend) {
        SimilarityIndex index = backend.build(List.of(SCAN), POSTGRES);

        assertThatThrownBy(() -> backend.judge(index, "SELECT FROM WHERE )(", 5))
                .isInstanceOf(SqlNotFingerprintableException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    @DisplayName("읽히지 않는 pool 항목은 건너뛸 뿐 적재를 죽이지 않는다")
    void unindexablePoolEntryIsSkippedNotFatal(SimilarityBackend backend) {
        SimilarityIndex index =
                backend.build(List.of(SCAN, new SafePoolEntry(9L, "SELECT FROM WHERE )(")), POSTGRES);

        assertThat(index.size()).isEqualTo(1);
    }
}
