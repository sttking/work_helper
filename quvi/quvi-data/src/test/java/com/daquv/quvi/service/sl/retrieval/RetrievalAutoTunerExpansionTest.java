package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.DomainTuningSummary;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.TuningResult;

/**
 * Purpose: invariant — table domain 의 auto-tune 은 recall 을 두 번 보고한다: seed 예산 K 의 점수순 top-K 와,
 *          같은 예산으로 운영처럼 join 1-hop 이웃까지 확장한 최종 결과(프롬프트에 실리는 집합). 질문과 닮지 않은
 *          브릿지 테이블은 seed 기준으로는 놓치고 최종 결과 기준으로만 담긴다. Expression domain 에는 확장이
 *          없어 최종 결과 값이 비어 있다.
 *
 * Rule: SLR-C8, SLR-C12
 */
class RetrievalAutoTunerExpansionTest {

    private static final long VERSION_ID = 42L;
    private static final int TABLE_K = 2;

    @Test
    @DisplayName("table 은 seed 예산 recall 곁에 Join 확장 후 최종 결과 recall 을 낸다")
    void tableReportsFinalResultRecallBesideSeedRecall() {
        List<TableRetriever.Entry> tables = List.of(
                new TableRetriever.Entry(1L, "sales", "매출 실적"),
                new TableRetriever.Entry(2L, "sales_target", "매출 목표"),
                new TableRetriever.Entry(3L, "sales_return", "매출 반품"),
                new TableRetriever.Entry(4L, "region", "지역 코드 마스터"),
                new TableRetriever.Entry(5L, "employee", "직원 인사 정보"));
        // region 은 질문과 닮지 않아 seed 로는 안 뽑히지만 sales 의 join 이웃이다.
        GoldCase gold = new GoldCase(1L, "매출 실적 알려줘", Set.of(1L, 4L));

        Map<String, Set<String>> adj = new HashMap<>();
        JoinAdjacencyIndex.link(adj, "sales", "region");

        GoldCaseLoader goldCaseLoader = mock(GoldCaseLoader.class);
        when(goldCaseLoader.resolveUniverseId(VERSION_ID)).thenReturn(7L);
        when(goldCaseLoader.load(VERSION_ID)).thenReturn(new GoldCaseLoader.GoldDataset(
                7L, 1, List.of(), List.of(gold), List.of(), tables, null, null));
        SettingService settingService = mock(SettingService.class);
        when(settingService.resolveExpressionTopK(VERSION_ID)).thenReturn(10);
        when(settingService.resolveTableTopK(VERSION_ID)).thenReturn(TABLE_K);
        JoinAdjacencyIndexLoader adjacencyLoader = mock(JoinAdjacencyIndexLoader.class);
        when(adjacencyLoader.load(any())).thenReturn(new JoinAdjacencyIndex(adj));

        RetrievalAutoTuner tuner = new RetrievalAutoTuner(goldCaseLoader, mock(RetrievalConfigService.class),
                settingService, mock(RetrievalSimulator.class), mock(VersionWriteGuard.class), adjacencyLoader);

        TuningResult result = tuner.tune(VERSION_ID, null);

        DomainTuningSummary table = result.table();
        assertThat(table.evaluatedCases()).isEqualTo(1);
        assertThat(table.beforeRecall()).as("seed 예산 top-2 에는 region 이 없다").isZero();
        assertThat(table.beforeExpandedRecall()).as("sales 를 따라 region 이 들어온 최종 결과").isEqualTo(1.0);
        assertThat(table.afterExpandedRecall()).isNotNull();
        assertThat(result.expression().beforeExpandedRecall()).isNull();
        assertThat(result.expression().afterExpandedRecall()).isNull();
    }
}
