package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.dto.sl.ReferenceGraphDto;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.freeCol;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Semantic Layer 화면이 Element 마다 보이는 "쓰는 Expression·Join 수" 와, Expression·Join
 * 마다 보이는 "참조하는 Element 목록" 은 같은 매칭에서 나온다. 어느 Element 의 이름도 아닌 한정자 없는 식별자와 Model 로
 * 풀리지 않는 한정자는 Element 로 세지 않고 판정하지 않은 식별자로 남는다.
 */
@ExtendWith(MockitoExtension.class)
class SlReferenceGraphTest {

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

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks
    private SlCascadeService service;

    private final SemanticTable orders = createTable(1L, "orders", "ORDERS");
    private final SemanticTable store = createTable(2L, "store", "STORE");
    private final SemanticColumn orderStatus = createColumn(11L, 1L, "order_status", "ORDER_STATUS");
    private final SemanticColumn orderStoreId = createColumn(12L, 1L, "store_id", "STORE_ID");
    private final SemanticColumn storeId = createColumn(21L, 2L, "store_id", "STORE_ID");
    private final SemanticColumn regionCode = createColumn(22L, 2L, "region_code", "REGION_CODE");

    private final SemanticExpression paid = createExpression(100L, "paid_order", "ORDERS.ORDER_STATUS IN ('30', '40')");
    private final SemanticExpression region = createExpression(101L, "region_label",
            "COALESCE(REGION_NAME, STORE.REGION_CODE, r.NAME)");
    private final SemanticJoin ordersStore = createJoinFull(200L, VERSION_ID,
            "INNER JOIN STORE ON STORE.STORE_ID = ORDERS.STORE_ID", null);

    @BeforeEach
    void version() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders, store));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of(orderStatus, orderStoreId, storeId, regionCode));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of(paid, region));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(ordersStore));

        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(paid.getExpr()), any()))
                .thenReturn(analyzed().columns(col("ORDERS", "ORDER_STATUS")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(region.getExpr()), any()))
                .thenReturn(analyzed().columns(col(null, "REGION_NAME"), col("STORE", "REGION_CODE"),
                        freeCol("r", "NAME")).build());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(ordersStore.getExpr()), any()))
                .thenReturn(analyzed().tables("STORE")
                        .columns(col("STORE", "STORE_ID"), col("ORDERS", "STORE_ID")).build());
    }

    @Test
    @DisplayName("Element 의 exprCount 는 그 Element 를 목록에 둔 Expression·Join 의 수와 같다")
    void countsAgreeWithLists() {
        ReferenceGraphDto graph = service.computeReferenceGraph(VERSION_ID);

        for (Map.Entry<Long, ReferenceGraphDto.RefCount> e : graph.getColumns().entrySet()) {
            long listed = graph.getExpressions().values().stream().filter(r -> r.getColumnIds().contains(e.getKey())).count()
                    + graph.getJoins().values().stream().filter(r -> r.getColumnIds().contains(e.getKey())).count();
            assertThat(e.getValue().getExprCount()).as("element %s", e.getKey()).isEqualTo((int) listed);
        }
        assertThat(graph.getJoins().get(200L).getColumnIds()).containsExactlyInAnyOrder(21L, 12L);
        assertThat(graph.getJoins().get(200L).getTableIds()).containsExactlyInAnyOrder(1L, 2L);
        assertThat(graph.getExpressions().get(100L).getColumnIds()).containsExactly(11L);
    }

    @Test
    @DisplayName("카탈로그에 없는 한정자 없는 식별자와 Model 로 풀리지 않는 한정자는 Element 가 아니라 판정하지 않은 식별자다")
    void bareAndForeignQualifiersAreUnchecked() {
        ReferenceGraphDto.Refs refs = service.computeReferenceGraph(VERSION_ID).getExpressions().get(101L);

        assertThat(refs.getColumnIds()).containsExactly(22L);
        assertThat(refs.getTableIds()).containsExactly(2L);
        assertThat(refs.getUnchecked()).containsExactlyInAnyOrder("REGION_NAME", "NAME");
    }
}
