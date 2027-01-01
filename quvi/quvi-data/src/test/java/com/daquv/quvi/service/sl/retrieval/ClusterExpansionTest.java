package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — model retrieval 의 좁힘 단위는 테이블이 아니라 클러스터다.
 *
 * <p>여기서 잠그는 주장 셋:
 * <ol>
 *   <li>top-K 는 상위 K 개 테이블이 아니라 seed 를 순위대로 확장하며 채우는 예산이다 —
 *       그래서 K 를 올려도 결과가 그대로인 구간이 있다.</li>
 *   <li>클러스터는 반으로 잘리지 않는다 — 마지막 클러스터는 예산을 넘겨도 통째로 들어온다.</li>
 *   <li>한 seed 는 예산의 절반을 넘게 가져갈 수 없고, 그 규칙은 seed 에만 걸린다 —
 *       주제 테이블이 허브를 끌어오는 것은 되고, 허브가 자기 이웃 전부를 끌어오는 것은 안 된다.</li>
 * </ol>
 *
 * Rule: SLR-A3, SLR-C3, SLR-I12, SLR-I13
 */
class ClusterExpansionTest {

    private static JoinAdjacencyIndex graph(String... pairs) {
        Map<String, Set<String>> adj = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            JoinAdjacencyIndex.link(adj, pairs[i], pairs[i + 1]);
        }
        return new JoinAdjacencyIndex(adj);
    }

    @Test
    @DisplayName("seed 하나가 이웃을 데려오고, 이웃은 같은 클러스터로 함께 들어온다")
    void seedPullsItsNeighbors() {
        JoinAdjacencyIndex g = graph("sales", "bridge", "bridge", "customer");

        ClusterExpansion.Result r = ClusterExpansion.expand(List.of("sales"), g, 10);

        // bridge 는 점수를 하나도 못 받았지만 sales 를 따라 들어온다 — 이 기능의 요점.
        assertThat(r.tables()).containsExactly("sales", "bridge");
        assertThat(r.neighborOf()).containsEntry("bridge", "sales");
        assertThat(r.seedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("이웃은 다시 확장하지 않는다 — 1-hop 은 seed 로부터만이다")
    void neighborsDoNotExpand() {
        JoinAdjacencyIndex g = graph("sales", "bridge", "bridge", "customer");

        ClusterExpansion.Result r = ClusterExpansion.expand(List.of("sales"), g, 10);

        // customer 는 bridge 의 이웃이지 sales 의 이웃이 아니다.
        assertThat(r.tables()).doesNotContain("customer");
    }

    @Test
    @DisplayName("이웃으로 들어온 model 이 뒤 순위에 다시 나와도 seed 가 되지 않는다 — 확장도, seed 계수도 없다")
    void aNeighborThatAlsoRanksIsNotExpandedAgain() {
        JoinAdjacencyIndex g = graph("sales", "bridge", "bridge", "customer");

        ClusterExpansion.Result r = ClusterExpansion.expand(List.of("sales", "bridge"), g, 10);

        // bridge 는 sales 의 이웃으로 이미 들어왔다. 순위에 다시 나왔다고 확장하면 customer 가
        // sales 로부터 2-hop 으로 들어오고, customer 의 seed 가 이웃인 bridge 로 기록된다.
        assertThat(r.tables()).containsExactly("sales", "bridge");
        assertThat(r.neighborOf()).containsExactly(Map.entry("bridge", "sales"));
        assertThat(r.seedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("클러스터가 통째로 들어오므로 예산을 올려도 결과가 그대로인 구간이 있다")
    void raisingBudgetInsideAClusterChangesNothing() {
        JoinAdjacencyIndex g = graph("sales", "n1", "sales", "n2", "sales", "n3");
        List<String> ranked = List.of("sales");

        // 확장이 켜지는 예산(차수 3 → K >= 6) 위에서는 K 를 올려도 같은 4개다.
        for (int k = 6; k <= 12; k++) {
            assertThat(ClusterExpansion.expand(ranked, g, k).tables())
                    .containsExactly("sales", "n1", "n2", "n3");
        }
    }

    @Test
    @DisplayName("예산이 클러스터 하나를 감당 못 하면 확장이 아예 안 켜진다 — 두 규칙의 접점이다")
    void aBudgetTooSmallForTheClusterSuppressesExpansion() {
        JoinAdjacencyIndex g = graph("sales", "n1", "sales", "n2", "sales", "n3");

        // 차수 3 인 seed 는 예산 5 에서 절반(2.5)을 넘으므로 확장하지 않는다. "K=1 로 검색해도
        // 이웃이 줄줄이 달려온다" 는 그림은 예산이 그 클러스터를 감당할 때만 성립한다.
        assertThat(ClusterExpansion.expand(List.of("sales"), g, 5).tables())
                .containsExactly("sales");
        assertThat(ClusterExpansion.expand(List.of("sales"), g, 6).tables()).hasSize(4);
    }

    @Test
    @DisplayName("마지막 클러스터는 예산을 넘겨도 통째로 들어온다 — 반쪽 join 경로는 쓸모가 없다")
    void lastClusterOverflowsRatherThanSplits() {
        JoinAdjacencyIndex g = graph("a", "a1", "b", "b1", "b", "b2");

        ClusterExpansion.Result r = ClusterExpansion.expand(List.of("a", "b"), g, 4);

        // a 클러스터로 2개를 채운 뒤 예산 4 가 아직 안 찼으므로 b 가 seed 가 되고,
        // b 의 클러스터(b, b1, b2)가 통째로 들어와 최종이 5 로 예산을 넘는다.
        assertThat(r.tables()).containsExactly("a", "a1", "b", "b1", "b2");
    }

    @Test
    @DisplayName("예산이 이미 찼으면 다음 seed 는 시작도 하지 않는다")
    void budgetIsCheckedBeforeExpanding() {
        JoinAdjacencyIndex g = graph("a", "a1");

        ClusterExpansion.Result r = ClusterExpansion.expand(List.of("a", "b", "c"), g, 2);

        assertThat(r.tables()).containsExactly("a", "a1");
        assertThat(r.seedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("차수가 예산의 절반을 넘는 seed 는 확장하지 않고 자기만 들어온다")
    void hubSeedDoesNotExpand() {
        Map<String, Set<String>> adj = new HashMap<>();
        for (int i = 0; i < 500; i++) {
            JoinAdjacencyIndex.link(adj, "hub", "t" + i);
        }
        JoinAdjacencyIndex g = new JoinAdjacencyIndex(adj);

        ClusterExpansion.Result r = ClusterExpansion.expand(List.of("hub", "topic"), g, 30);

        assertThat(r.tables()).containsExactly("hub", "topic");
        assertThat(r.skipped()).singleElement()
                .satisfies(s -> {
                    assertThat(s.seedName()).isEqualTo("hub");
                    assertThat(s.degree()).isEqualTo(500);
                });
    }

    @Test
    @DisplayName("규칙은 seed 에만 걸린다 — 주제 테이블은 허브를 끌어올 수 있다")
    void aTopicTableStillPullsInTheHub() {
        Map<String, Set<String>> adj = new HashMap<>();
        for (int i = 0; i < 500; i++) {
            JoinAdjacencyIndex.link(adj, "hub", "t" + i);
        }
        JoinAdjacencyIndex g = new JoinAdjacencyIndex(adj);

        // t0 의 차수는 1 이라 확장한다. 이웃인 hub 의 차수(500)는 보지 않는다.
        ClusterExpansion.Result r = ClusterExpansion.expand(List.of("t0"), g, 30);

        assertThat(r.tables()).containsExactly("t0", "hub");
        assertThat(r.skipped()).isEmpty();
    }

    @Test
    @DisplayName("임계는 정확히 예산의 절반이다 — K/2 는 확장하고 K/2+1 은 안 한다")
    void thresholdIsExactlyHalfTheBudget() {
        Map<String, Set<String>> exactly = new HashMap<>();
        for (int i = 0; i < 5; i++) JoinAdjacencyIndex.link(exactly, "a", "n" + i);
        Map<String, Set<String>> oneMore = new HashMap<>();
        for (int i = 0; i < 6; i++) JoinAdjacencyIndex.link(oneMore, "a", "n" + i);

        assertThat(ClusterExpansion.expand(List.of("a"), new JoinAdjacencyIndex(exactly), 10).tables())
                .hasSize(6);
        assertThat(ClusterExpansion.expand(List.of("a"), new JoinAdjacencyIndex(oneMore), 10).tables())
                .containsExactly("a");
    }

    @Test
    @DisplayName("최종 크기는 예산의 1.5 배를 넘지 않는다 — 별도 하드 상한이 필요 없는 이유")
    void finalSizeIsBoundedByOneAndAHalfBudgets() {
        // 확장을 시작할 때 |result| <= K-1 이고, 그 seed 가 더하는 것은 자기 1 개 + 이웃 최대 K/2 개
        // (그보다 크면 확장하지 않는다). 그래서 최종은 항상 K + K/2 이하다. 오버플로를 따로 자를
        // 장치를 두면 클러스터를 반으로 자르는 예외를 다시 만들게 된다.
        java.util.Random rnd = new java.util.Random(20260923L);
        for (int trial = 0; trial < 500; trial++) {
            int budget = 2 + rnd.nextInt(60);
            int nodes = 1 + rnd.nextInt(40);
            Map<String, Set<String>> adj = new HashMap<>();
            for (int e = 0; e < nodes * 3; e++) {
                JoinAdjacencyIndex.link(adj, "m" + rnd.nextInt(nodes), "m" + rnd.nextInt(nodes));
            }
            List<String> ranked = new java.util.ArrayList<>();
            for (int i = 0; i < nodes; i++) ranked.add("m" + i);
            java.util.Collections.shuffle(ranked, rnd);

            int size = ClusterExpansion.expand(ranked, new JoinAdjacencyIndex(adj), budget)
                    .tables().size();

            assertThat(size).as("budget=%d nodes=%d", budget, nodes)
                    .isLessThanOrEqualTo(budget + budget / 2);
        }
    }

    @Test
    @DisplayName("인접이 비면 종전과 같은 상위 K 개 테이블이 된다 — 확장 실패는 좁힘을 망가뜨리지 않는다")
    void emptyGraphDegradesToPlainTopK() {
        ClusterExpansion.Result r = ClusterExpansion.expand(
                List.of("a", "b", "c", "d"), JoinAdjacencyIndex.empty(), 3);

        assertThat(r.tables()).containsExactly("a", "b", "c");
        assertThat(r.neighborOf()).isEmpty();
    }
}
