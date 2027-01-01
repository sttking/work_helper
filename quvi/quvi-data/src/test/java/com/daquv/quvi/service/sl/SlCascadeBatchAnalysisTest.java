package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTableFull;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 사라지는 컬럼이 여러 model 에 걸쳐 여럿이고 model 삭제까지 섞여도, 한 배치의 cascade 산출은
 * version 의 join·expression 을 하나에 한 번씩만 분석한다. import 미리보기의 원소별 수와 model 합계도 그 한 벌에서
 * 나온다.
 *
 * Rule: SL-C4
 */
@ExtendWith(MockitoExtension.class)
class SlCascadeBatchAnalysisTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private SqlIdentifierRewriter sqlIdentifierRewriter;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks
    private SlCascadeService service;

    private final SemanticTable orders = createTableFull(1L, VERSION_ID, "orders", null, null, null, "orders");
    private final SemanticTable items = createTableFull(2L, VERSION_ID, "items", null, null, null, "items");
    private final SemanticTable stores = createTableFull(3L, VERSION_ID, "stores", null, null, null, "stores");

    private final SemanticColumn ordersA = createColumn(11L, 1L, "a", ColumnVisibility.INCLUDED, "number", "a");
    private final SemanticColumn ordersB = createColumn(12L, 1L, "b", ColumnVisibility.INCLUDED, "number", "b");
    private final SemanticColumn itemsC = createColumn(21L, 2L, "c", ColumnVisibility.INCLUDED, "number", "c");

    private final SemanticExpression onA = createExpression(101L, "on_a", "SUM(orders.a)");
    private final SemanticExpression onB = createExpression(102L, "on_b", "SUM(orders.b)");
    private final SemanticExpression onC = createExpression(103L, "on_c", "SUM(items.c)");
    private final SemanticExpression onStores = createExpression(104L, "on_stores", "COUNT(stores.id)");
    private final SemanticJoin aToC = createJoinFull(201L, VERSION_ID,
            "INNER JOIN items ON items.c = orders.a", null);

    private final Map<String, Integer> analyzed = new HashMap<>();

    @BeforeEach
    void catalog() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders, items, stores));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(onA, onB, onC, onStores));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(aToC));

        Map<String, AnalyzeSqlResult> results = Map.of(
                onA.getExpr(), analyzed().columns(col("orders", "a")).build(),
                onB.getExpr(), analyzed().columns(col("orders", "b")).build(),
                onC.getExpr(), analyzed().columns(col("items", "c")).build(),
                onStores.getExpr(), analyzed().tables("stores").columns(col("stores", "id")).build(),
                aToC.getExpr(), analyzed().tables("items")
                        .columns(col("items", "c"), col("orders", "a")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), anyString(), any())).thenAnswer(inv -> {
            String expr = inv.getArgument(1);
            analyzed.merge(expr, 1, Integer::sum);
            return results.get(expr);
        });
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), anyString(), any())).thenAnswer(inv -> {
            String expr = inv.getArgument(1);
            analyzed.merge(expr, 1, Integer::sum);
            return results.get(expr);
        });
    }

    @Test
    @DisplayName("미리보기의 원소별 수와 model 합계를 세는 동안 join·expression 은 하나에 한 번씩만 분석된다")
    void perColumnPreview_analyzesEachExprOnce() {
        Map<SemanticTable, List<SemanticColumn>> stale = new LinkedHashMap<>();
        stale.put(orders, List.of(ordersA, ordersB));
        stale.put(items, List.of(itemsC));

        Map<Long, SlCascadeService.ColumnImpacts> impacts = service.computeImpactsPerColumn(VERSION_ID, stale);

        assertThat(analyzed).containsOnlyKeys(onA.getExpr(), onB.getExpr(), onC.getExpr(),
                onStores.getExpr(), aToC.getExpr());
        assertThat(analyzed.values()).containsOnly(1);

        SlCascadeService.ColumnImpacts ofOrders = impacts.get(1L);
        assertThat(ofOrders.byColumnId().get(11L).dependentExpressions()).containsExactly(onA);
        assertThat(ofOrders.byColumnId().get(11L).dependentJoins()).containsExactly(aToC);
        assertThat(ofOrders.byColumnId().get(12L).dependentExpressions()).containsExactly(onB);
        assertThat(ofOrders.byColumnId().get(12L).dependentJoins()).isEmpty();
        assertThat(ofOrders.total().dependentExpressions()).containsExactly(onA, onB);
        assertThat(ofOrders.total().dependentJoins()).containsExactly(aToC);

        SlCascadeService.ColumnImpacts ofItems = impacts.get(2L);
        assertThat(ofItems.total().dependentExpressions()).containsExactly(onC);
        assertThat(ofItems.byColumnId().get(21L).dependentJoins()).containsExactly(aToC);
    }

    @Test
    @DisplayName("model 삭제와 컬럼 내림을 한 배치로 산출해도 join·expression 은 하나에 한 번씩만 분석된다")
    void goneTablesAndLoweredColumns_analyzeEachExprOnce() {
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of());
        Map<SemanticTable, List<SemanticColumn>> lowered = new LinkedHashMap<>();
        lowered.put(orders, List.of(ordersA));
        lowered.put(items, List.of(itemsC));

        List<SlCascadeService.InactiveCascadeImpact> impacts =
                service.computeImpacts(VERSION_ID, List.of(stores), lowered);

        assertThat(analyzed.values()).hasSize(5).containsOnly(1);
        assertThat(impacts).hasSize(3);
        assertThat(impacts.get(0).dependentExpressions()).containsExactly(onStores);
        assertThat(impacts.get(1).dependentExpressions()).containsExactly(onA);
        assertThat(impacts.get(2).dependentExpressions()).containsExactly(onC);
    }
}
