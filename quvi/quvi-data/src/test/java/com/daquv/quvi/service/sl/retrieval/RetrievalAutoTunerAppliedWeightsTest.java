package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.DomainTuningSummary;

/**
 * Purpose: invariant — auto-tune 이 보고하는 반영 후 recall 은 Proposal 을 반영한 weight(현재 값 위에 바뀐 값을
 *          덮은 것)로 운영 retriever 가 내는 top-K 의 recall 과 같다. 저장 표현은 0.01 로 반올림되므로, 격자점의
 *          정확한 방향으로 재면 반영 뒤 프롬프트가 받지 않는 top-K 를 재게 된다 — 현재 bm25 가 작으면 반올림이
 *          유사도 비중을 통째로 0 으로 만들어 그 차이가 크다.
 *
 * Rule: SLR-C18
 */
class RetrievalAutoTunerAppliedWeightsTest {

    private static final long VERSION_ID = 42L;
    private static final int TABLE_K = 2;

    @Test
    @DisplayName("반영 후 recall 은 반올림된 저장 표현으로 운영이 내는 top-K 의 recall 이다")
    void reportedAfterRecallIsTheAppliedWeightsRuntimeRecall() {
        List<TableRetriever.Entry> tables = List.of(
                new TableRetriever.Entry(1L, "t0_인사", "단가 단가 단가"),
                new TableRetriever.Entry(2L, "t1_주문", "반품 인사"),
                new TableRetriever.Entry(3L, "t2_월별", "지역 코드 직원 목표 월별"),
                new TableRetriever.Entry(4L, "t3_단가", "인사 코드 단가 지역"),
                new TableRetriever.Entry(5L, "t4_코드", "코드 주문 실적"),
                new TableRetriever.Entry(6L, "t5_실적", "상품 지역 월별"),
                new TableRetriever.Entry(7L, "t6_반품", "실적 인사 월별"),
                new TableRetriever.Entry(8L, "t7_인사", "월별 매출 목표 매출"));
        List<GoldCase> cases = List.of(
                new GoldCase(1L, "월별 매출 목표 주문", Set.of(5L)),
                new GoldCase(2L, "월별 지역 반품 주문", Set.of(6L)),
                new GoldCase(3L, "단가 직원", Set.of(3L)),
                new GoldCase(4L, "주문 반품", Set.of(2L)));
        // bm25 를 이 값에 고정하면 token_set·ngram 이 0.005 근처로 작아져 0.01 반올림에 방향이 크게 움직인다.
        Map<String, Double> current = Map.of(
                RetrievalConfigKeys.WEIGHT_BM25, 0.01,
                RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, 2.0,
                RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, 0.5,
                RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, 0.5);

        GoldCaseLoader goldCaseLoader = mock(GoldCaseLoader.class);
        when(goldCaseLoader.resolveUniverseId(VERSION_ID)).thenReturn(7L);
        when(goldCaseLoader.load(VERSION_ID)).thenReturn(new GoldCaseLoader.GoldDataset(
                7L, cases.size(), List.of(), cases, List.of(), tables, null, null));
        SettingService settingService = mock(SettingService.class);
        when(settingService.resolveExpressionTopK(VERSION_ID)).thenReturn(10);
        when(settingService.resolveTableTopK(VERSION_ID)).thenReturn(TABLE_K);
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        when(retrievalConfigService.resolveAll(eq(VERSION_ID), any())).thenReturn(current);
        JoinAdjacencyIndexLoader adjacencyLoader = mock(JoinAdjacencyIndexLoader.class);
        when(adjacencyLoader.load(any())).thenReturn(new JoinAdjacencyIndex(new HashMap<>()));

        RetrievalAutoTuner tuner = new RetrievalAutoTuner(goldCaseLoader, retrievalConfigService,
                settingService, mock(RetrievalSimulator.class), mock(VersionWriteGuard.class), adjacencyLoader);

        DomainTuningSummary table = tuner.tune(VERSION_ID, null).table();

        Map<String, Double> applied = new HashMap<>(current);
        applied.putAll(table.changedWeights());
        TableRetriever runtime = RetrievalSimulator.buildTableRetriever(tables, applied);
        RetrievalEvaluator.TopKFn prompt = (c, k) -> runtime.searchTopN(c.query(), k).stream()
                .map(TableRetriever.SearchResult::tableId)
                .collect(Collectors.toSet());
        assertThat(table.afterRecall()).isEqualTo(RetrievalEvaluator.setRecall(prompt, cases, TABLE_K));
    }
}
