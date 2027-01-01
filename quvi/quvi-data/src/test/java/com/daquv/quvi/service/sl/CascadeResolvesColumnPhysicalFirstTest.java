package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.ReferenceGraphDto;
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
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 본문 속 컬럼 참조는 그 semantic table 안에서 물리 column 이 먼저, semantic 이름은 폴백으로 풀린다.
 * 한 semantic column 의 semantic 이름이 같은 semantic table 의 다른 컬럼(질의 표면에서 내려간 것 포함)의 물리 column 과
 * 같으면, 그 이름을 쓴 본문은 물리 column 쪽의 것이다 — semantic 이름 쪽 컬럼을 내리거나 지워도 걷히지 않고, 그 컬럼의
 * rename 이 그 토큰을 고쳐 쓰지 않으며, 참조 수도 물리 column 쪽으로 센다.
 *
 * Rule: SL-A1
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CascadeResolvesColumnPhysicalFirstTest {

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

    private final SemanticTable orders = createTable(1L, "orders", "TB_ORD");
    private final SemanticTable customers = createTable(2L, "customers", "TB_CUST");
    // statusLabel 의 semantic 이름 "status" 는 orderState 의 물리 column 이다.
    private final SemanticColumn statusLabel = createColumn(11L, 1L, "status", "STAT_CD");
    private final SemanticColumn orderState =
            createColumn(12L, 1L, "order_state", ColumnVisibility.EXCLUDED, "string", "STATUS");

    private final SemanticExpression readsPhysical = createExpression(100L, "open_orders",
            "SUM(CASE WHEN orders.status = 'O' THEN 1 END)");
    private final SemanticExpression readsSemanticName = createExpression(101L, "labelled_orders",
            "COUNT(orders.STAT_CD)");
    private final SemanticJoin joinOnPhysical = createJoinFull(200L, VERSION_ID,
            "INNER JOIN customers ON customers.id = orders.customer_id AND orders.status = 'O'", null);

    @BeforeEach
    void version() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(customers, orders));
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(statusLabel, orderState));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of(statusLabel, orderState));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(readsPhysical, readsSemanticName));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(joinOnPhysical));

        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(readsPhysical.getExpr()), any()))
                .thenReturn(analyzed().columns(col("orders", "status")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(readsSemanticName.getExpr()), any()))
                .thenReturn(analyzed().columns(col("orders", "STAT_CD")).build());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(joinOnPhysical.getExpr()), any()))
                .thenReturn(analyzed().tables("customers")
                        .columns(col("customers", "id"), col("orders", "customer_id"), col("orders", "status"))
                        .build());
    }

    @Test
    @DisplayName("semantic 이름이 다른 컬럼의 물리 column 과 같은 컬럼을 내려도 그 물리 column 을 읽는 본문은 걷히지 않는다")
    void exclusion_leavesBodiesReadingTheOtherColumnsPhysicalColumn() {
        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, orders, List.of(statusLabel));

        assertThat(impact.dependentExpressions()).containsExactly(readsSemanticName);
        assertThat(impact.dependentJoins()).isEmpty();
    }

    @Test
    @DisplayName("질의 표면에서 내려간 컬럼의 물리 column 도 그 컬럼의 참조다")
    void inactiveColumnsPhysicalColumn_isItsOwnReference() {
        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, orders, List.of(orderState));

        assertThat(impact.dependentExpressions()).containsExactly(readsPhysical);
        assertThat(impact.dependentJoins()).containsExactly(joinOnPhysical);
    }

    @Test
    @DisplayName("semantic 이름이 다른 컬럼의 물리 column 인 컬럼을 rename 하면 그 이름을 쓴 본문을 고쳐 쓰지 않는다")
    void rename_doesNotRewriteTheOtherColumnsPhysicalColumn() {
        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, orders, statusLabel, "status");

        assertThat(impact.dependentExpressions()).isEmpty();
        assertThat(impact.dependentJoins()).isEmpty();
    }

    @Test
    @DisplayName("화면의 semantic column 별 참조 수도 물리 column 쪽으로 센다")
    void referenceCount_attributesToThePhysicalColumn() {
        ReferenceGraphDto graph = service.computeReferenceGraph(VERSION_ID);

        assertThat(graph.getColumns().get(11L).getExprCount()).isEqualTo(1);
        assertThat(graph.getColumns().get(12L).getExprCount()).isEqualTo(2);
        assertThat(graph.getExpressions().get(100L).getColumnIds()).containsExactly(12L);
        assertThat(graph.getExpressions().get(101L).getColumnIds()).containsExactly(11L);
    }
}
