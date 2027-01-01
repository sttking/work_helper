package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 점수순 후보를 클러스터 단위로 넓혀 최종 semantic table 집합을 만든다.
 *
 * <p>invariant: top-K 는 상위 K 개 테이블이 아니라 <b>seed 를 순위대로 확장하며 채우는 예산</b>이다.
 * 예산 판정은 확장을 시작하기 전에만 하므로 <b>마지막 클러스터는 예산을 넘겨도 통째로 들어온다</b> —
 * join 경로의 절반은 쓸모가 없기 때문이다. 따라서 K 를 올려도 결과가 그대로인 구간이 있다.
 *
 * <p>invariant: <b>한 seed 는 예산의 절반을 넘게 가져갈 수 없다</b> — 1-hop 차수가 {@code budget/2}
 * 를 넘는 seed 는 확장하지 않고 자기만 들어온다. 규칙이 seed 에만 걸리는 비대칭은 의도다(주제
 * 테이블이 허브를 끌어오는 것은 답이고, 허브가 자기 이웃 전부를 끌어오는 것은 질문이 아니다).
 * 이웃은 다시 확장하지 않는다(1-hop) — 뒤에서 점수 순위에 다시 나와도 seed 로 세지 않는다.
 */
public final class ClusterExpansion {

    private ClusterExpansion() {
    }

    /** @param seedName 확장 없이 자기만 들어온 seed (차수 초과) */
    public record Skipped(String seedName, int degree) {}

    /**
     * @param tables 최종 집합. seed 가 자기 이웃보다 앞에 오는 순서다.
     * @param neighborOf 이웃 → 그를 데려온 seed. 점수가 없는 원소의 "왜 들어왔는가" 다.
     */
    public record Result(LinkedHashSet<String> tables,
                         Map<String, String> neighborOf,
                         List<Skipped> skipped,
                         int seedCount) {}

    public static Result expand(List<String> rankedNames, JoinAdjacencyIndex adjacency, int budget) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        Map<String, String> neighborOf = new LinkedHashMap<>();
        List<Skipped> skipped = new ArrayList<>();
        int seeds = 0;
        if (rankedNames == null || budget <= 0) {
            return new Result(out, neighborOf, skipped, 0);
        }
        JoinAdjacencyIndex adj = adjacency == null ? JoinAdjacencyIndex.empty() : adjacency;

        for (String seed : rankedNames) {
            if (seed == null) continue;
            // 판정은 확장을 시작하기 전에만 — 마지막 클러스터는 통째로 들어온다.
            if (out.size() >= budget) break;
            // 이미 들어온 이름(앞 seed 의 이웃)은 건너뛴다 — 확장하면 2-hop 이 되고 이웃이 이웃을 가리킨다.
            if (!out.add(seed)) continue;
            seeds++;

            Set<String> nb = adj.neighbors(seed);
            // degree*2 > budget ⇔ degree > budget/2. 정수 나눗셈으로 임계가 흔들리지 않도록 곱으로 쓴다.
            if (nb.size() * 2 > budget) {
                skipped.add(new Skipped(seed, nb.size()));
                continue;
            }
            for (String n : nb) {
                if (out.add(n)) {
                    neighborOf.put(n, seed);
                }
            }
        }
        return new Result(out, neighborOf, skipped, seeds);
    }
}
