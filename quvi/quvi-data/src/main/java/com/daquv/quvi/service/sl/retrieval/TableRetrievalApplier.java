package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;

import com.daquv.quvi.service.SettingService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 좁힘의 단위는 테이블이 아니라 <b>클러스터</b>다 — top-K 는 상위 K 개 테이블이 아니라 seed 를
 * 순위대로 확장하며 채우는 예산이고, seed 가 뽑히면 join 1-hop 이웃이 같이 들어온다
 * ({@link ClusterExpansion}). 브릿지·매핑·코드 마스터 테이블은 자기 description 이 질문과 닮지
 * 않는 것이 정상이라 유사도로는 영원히 보이지 않기 때문이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TableRetrievalApplier {

    private final TableRetrieverLoader tableRetrieverLoader;
    private final JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;
    private final SettingService settingService;

    /**
     * 좁힌 결과와, 원소마다 왜 들어왔는가.
     *
     * @param seedRanks  질문과 닮아 뽑힌 semantic table → 순위(1부터)
     * @param neighborOf join 이웃이라 함께 들어온 semantic table → 그를 데려온 seed
     */
    public record Narrowing(Set<String> tables, Map<String, Integer> seedRanks, Map<String, String> neighborOf) {
    }

    /** @return 좁힘 적용 시 semantic table name set, 미적용 시 null (caller가 전체 inline). */
    public Set<String> resolveTableFilter(Long versionId, String userId, String query) {
        Narrowing narrowing = narrow(versionId, userId, query);
        return narrowing == null ? null : narrowing.tables();
    }

    /** @return 좁힘 미적용이면 null — corpus 가 예산 안이라 전체가 곧 후보다. */
    public Narrowing narrow(Long versionId, String userId, String query) {
        return narrow(versionId, userId, query, null);
    }

    /** @param onOutcome 검색을 했으면 좁혔든 안 했든 한 번 불린다. null 이면 알리지 않는다. */
    public Narrowing narrow(Long versionId, String userId, String query, Consumer<RetrievalOutcome> onOutcome) {
        if (versionId == null) {
            return null;
        }
        if (query == null || query.isBlank()) {
            return null;
        }
        TableRetriever retriever = tableRetrieverLoader.load(versionId);
        int seedBudget = resolveTopK(versionId);
        if (retriever.corpusSize() <= seedBudget) {
            report(onOutcome, seedBudget, retriever.corpusSize(), null);
            return null;
        }

        // seed 는 예산 개수면 충분하다 — 확장이 하나도 안 붙는 최악에도 예산은 seed 로만 찬다.
        List<String> ranked = new ArrayList<>(retriever.searchTopNNames(query, seedBudget));
        if (ranked.isEmpty()) {
            report(onOutcome, seedBudget, retriever.corpusSize(), null);
            return null;
        }

        ClusterExpansion.Result expanded = ClusterExpansion.expand(
                ranked, joinAdjacencyIndexLoader.load(versionId), seedBudget);
        Set<String> names = expanded.tables();
        if (names.isEmpty()) {
            report(onOutcome, seedBudget, retriever.corpusSize(), null);
            return null;
        }
        log.info("[TableRetrieval] versionId={} userId={} corpusSize={} seedBudget={} seeds={} neighbors={} hubsNotExpanded={} narrowedTo={}",
                versionId, userId, retriever.corpusSize(), seedBudget, expanded.seedCount(),
                expanded.neighborOf().size(), expanded.skipped().size(), names.size());
        Map<String, Integer> seedRanks = new LinkedHashMap<>();
        for (String name : names) {
            int rank = ranked.indexOf(name);
            if (rank >= 0 && !expanded.neighborOf().containsKey(name)) {
                seedRanks.put(name, rank + 1);
            }
        }
        Narrowing narrowing = new Narrowing(
                new LinkedHashSet<>(names), seedRanks, new LinkedHashMap<>(expanded.neighborOf()));
        report(onOutcome, seedBudget, retriever.corpusSize(), narrowing);
        return narrowing;
    }

    private static void report(Consumer<RetrievalOutcome> onOutcome, int topK, int corpusSize, Narrowing narrowing) {
        if (onOutcome == null) {
            return;
        }
        List<String> seeds = new ArrayList<>();
        List<Integer> ranks = new ArrayList<>();
        Map<String, String> neighborOf = Map.of();
        if (narrowing != null) {
            narrowing.seedRanks().entrySet().stream()
                    .sorted(Map.Entry.comparingByValue())
                    .forEach(e -> {
                        seeds.add(e.getKey());
                        ranks.add(e.getValue());
                    });
            neighborOf = narrowing.neighborOf();
        }
        onOutcome.accept(new RetrievalOutcome(topK, corpusSize, seeds, ranks, neighborOf, null, null, null));
    }

    // K 는 그 version 의 값이다 — branch 에서 바꾼 K 로 그 branch 의 질의가 돈다.
    private int resolveTopK(Long versionId) {
        try {
            return settingService.resolveTableTopK(versionId);
        } catch (Exception e) {
            log.warn("[TableRetrieval] setting 조회 실패, default {} 사용: {}",
                    SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TABLE_TOP_K, e.toString());
            return SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TABLE_TOP_K;
        }
    }
}
