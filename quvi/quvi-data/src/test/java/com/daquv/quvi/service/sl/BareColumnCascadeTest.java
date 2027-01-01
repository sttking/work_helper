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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — expression·join 본문이 한정자 없이 쓴 컬럼도 그 컬럼의 참조다. 그 이름을 가진 semantic table 이
 * 카탈로그에 하나뿐이면 그 semantic column 을 질의 표면에서 내리거나 그 semantic column·semantic table 을 지울 때 본문이 함께
 * 걷히고, 다른 semantic table 도 같은 이름을 가졌으면 걷히지 않고(rename 이면 고쳐 쓰이지 않고) preview 에 보여 확인을
 * 요구한다.
 *
 * Rule: SL-I37, SL-I41, SL-I43
 */
@ExtendWith(MockitoExtension.class)
class BareColumnCascadeTest {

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

    private final SemanticTable orders = createTable(1L, "orders", "TB_ORD");
    private final SemanticTable customers = createTable(2L, "customers", "TB_CUST");
    private final SemanticColumn amount = createColumn(11L, 1L, "amount", "AMT");
    private final SemanticColumn status = createColumn(12L, 1L, "status", "STAT_CD");
    private final SemanticColumn region = createColumn(21L, 2L, "region", "RGN_CD");

    private final SemanticExpression paidAmount =
            createExpression(100L, "paid_amount", "SUM(CASE WHEN status = '01' THEN amount END)");
    private final SemanticExpression regionLabel = createExpression(101L, "region_label", "COALESCE(region, '-')");
    private final SemanticJoin bigOrders = createJoinFull(200L, VERSION_ID,
            "INNER JOIN customers ON customers.id = TB_ORD.customer_id AND AMT > 0", null);

    private void version(SemanticColumn... extraColumns) {
        List<SemanticColumn> columns = new ArrayList<>(List.of(amount, status, region));
        columns.addAll(List.of(extraColumns));
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(customers, orders));
        // 화면의 수는 semantic table 별 조회로 읽는다
        lenient().when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(columns);
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(paidAmount, regionLabel));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(bigOrders));

        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(paidAmount.getExpr()), any()))
                .thenReturn(analyzed().columns(col(null, "status"), col(null, "amount")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(regionLabel.getExpr()), any()))
                .thenReturn(analyzed().columns(col(null, "region")).build());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(bigOrders.getExpr()), any()))
                .thenReturn(analyzed().tables("customers")
                        .columns(col("customers", "id"), col("TB_ORD", "customer_id"), col(null, "AMT")).build());
    }

    @Test
    @DisplayName("한정자 없이 쓴 컬럼을 질의 표면에서 내리면 그 컬럼을 쓰는 expression·join 이 dependent 다")
    void exclusion_takesBodiesNamingTheColumnBare() {
        version();

        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, orders, List.of(amount));

        assertThat(impact.dependentExpressions()).containsExactly(paidAmount);
        assertThat(impact.dependentJoins()).containsExactly(bigOrders);
        assertThat(impact.unanalyzed().isEmpty()).isTrue();
        assertThat(impact.stopsExclusion()).isTrue();
    }

    @Test
    @DisplayName("semantic table 을 지우면 그 semantic table 의 컬럼을 한정자 없이 쓴 본문도 함께 걷는다")
    void tableDeletion_takesBodiesNamingItsColumnsBare() {
        version();

        SlCascadeService.InactiveCascadeImpact impact = service.computeImpactForTable(VERSION_ID, orders);

        assertThat(impact.dependentExpressions()).containsExactly(paidAmount);
        assertThat(impact.dependentJoins()).containsExactly(bigOrders);
    }

    @Test
    @DisplayName("다른 semantic table 도 가진 이름은 어느 쪽 참조인지 모르므로 걷지 않고 preview 에 보인다")
    void sharedBareName_isShownNotTaken() {
        version(createColumn(22L, 2L, "amount", "AMOUNT"));

        SlCascadeService.InactiveCascadeImpact excluded =
                service.computeImpactForColumns(VERSION_ID, orders, List.of(amount));

        assertThat(excluded.dependentExpressions()).isEmpty();
        assertThat(excluded.unanalyzed().expressions()).containsExactly(paidAmount);
        assertThat(excluded.dependentJoins()).containsExactly(bigOrders);
        assertThat(excluded.stopsExclusion()).isTrue();
        assertThat(service.buildPreview(excluded).getUnanalyzed())
                .extracting(e -> e.getName())
                .containsExactly("paid_amount");

        SlCascadeService.InactiveCascadeImpact deleted = service.computeImpactForTable(VERSION_ID, orders);

        // status 는 orders 만 가진 이름이라 paid_amount 는 지울 semantic table 의 본문이다.
        assertThat(deleted.dependentExpressions()).containsExactly(paidAmount);
        assertThat(deleted.unanalyzed().isEmpty()).isTrue();
    }

    @Test
    @DisplayName("다른 semantic table 도 가진 이름을 rename 하면 그 이름을 한정자 없이 쓴 본문은 고쳐 쓰지 않고 preview 에 보인다")
    void sharedBareName_renameShowsBodyWithoutRewritingIt() {
        version(createColumn(22L, 2L, "amount", "AMOUNT"));

        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, orders, amount, "amount");

        assertThat(impact.isEmpty()).isFalse();
        assertThat(impact.dependentExpressions()).isEmpty();
        assertThat(impact.unanalyzed().expressions()).containsExactly(paidAmount);
        assertThat(service.buildPreview(impact).getUnanalyzed())
                .extracting(e -> e.getName())
                .containsExactly("paid_amount");
    }

    @Test
    @DisplayName("다른 semantic table 의 컬럼만 한정자 없이 쓴 본문은 dependent 도 preview 대상도 아니다")
    void bareColumnOfAnotherTable_isUntouched() {
        version();

        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, orders, List.of(amount, status));

        assertThat(impact.dependentExpressions()).doesNotContain(regionLabel);
        assertThat(impact.unanalyzed().expressions()).doesNotContain(regionLabel);
    }

    @Test
    @DisplayName("화면의 semantic column 별 expression 수도 같은 귀속으로 센다")
    void referenceCount_attributesBareColumnsTheSameWay() {
        version();
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any()))
                .thenReturn(List.of(amount, status, region));

        ReferenceGraphDto graph = service.computeReferenceGraph(VERSION_ID);

        assertThat(graph.getColumns().get(11L).getExprCount()).isEqualTo(2);
        assertThat(graph.getExpressions().get(100L).getColumnIds()).containsExactlyInAnyOrder(11L, 12L);
        assertThat(graph.getExpressions().get(101L).getColumnIds()).containsExactly(21L);
    }
}
