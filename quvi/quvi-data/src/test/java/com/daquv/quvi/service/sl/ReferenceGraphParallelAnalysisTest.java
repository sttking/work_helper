package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.dto.sl.ReferenceGraphDto;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — Reference graph 계산은 Eval Case gold SQL 을 한 건씩 차례로 분석하지 않고 동시에 분석하며,
 * 동시에 분석해도 manifest 는 한 번만 읽는다.
 */
@ExtendWith(MockitoExtension.class)
class ReferenceGraphParallelAnalysisTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private SqlIdentifierRewriter sqlIdentifierRewriter;
    @Mock private SemanticService semanticService;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks
    private SlCascadeService service;

    private final SemanticTable orders = createTable(1L, "orders", "ORDERS");
    private final SemanticColumn orderStatus = createColumn(11L, 1L, "order_status", "ORDER_STATUS");

    private final AtomicInteger manifestLoads = new AtomicInteger();
    private SqlAnalysisService client;

    @BeforeEach
    void version() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of(orderStatus));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(List.of(
                EvalCase.builder().id(1).versionId(VERSION_ID).build(),
                EvalCase.builder().id(2).versionId(VERSION_ID).build()));
        when(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), any(), eq("goldSql")))
                .thenReturn(Map.of("1", "SELECT ORDER_STATUS FROM ORDERS", "2", "SELECT ORDER_STATUS FROM ORDERS"));

        when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenAnswer(inv -> {
            manifestLoads.incrementAndGet();
            return "{}";
        });
        client = new SqlAnalysisService(new SemanticLayerLoader("user1", semanticService, VERSION_ID), "postgres");
        when(evalCaseSqlAnalyzer.createShared(VERSION_ID)).thenReturn(client);
    }

    @Test
    @DisplayName("두 Eval Case 의 gold SQL 분석이 서로를 기다려도 끝난다 — 차례로 돌면 첫 분석이 두 번째를 끝내 기다린다")
    void evalCaseAnalysesOverlap() {
        CountDownLatch bothStarted = new CountDownLatch(2);
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), anyString(), eq(client))).thenAnswer(inv -> {
            client.semanticLayerLoader().loadSemanticLayer();
            bothStarted.countDown();
            if (!bothStarted.await(10, TimeUnit.SECONDS)) {
                throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "analyses did not overlap");
            }
            return analyzed().columns(col("ORDERS", "ORDER_STATUS")).build();
        });

        ReferenceGraphDto graph = service.computeReferenceGraph(VERSION_ID);

        assertThat(graph.getColumns().get(11L).getTestCount()).isEqualTo(2);
        assertThat(manifestLoads).as("manifest loads").hasValue(1);
    }
}
