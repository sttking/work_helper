package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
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

import java.util.List;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTableFull;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 한 소스에 이름이 같은 테이블이 schema 마다 있어 model 둘이 함께 서 있을 때, 한 model 을
 * 지우거나 이름을 바꾸는 cascade 는 다른 model 을 딛는 expression·join 을 건드리지 않는다. 그 이름을 든 model 이
 * 여럿인 물리 테이블 이름만 쓴 문장은 어느 model 의 것으로도 세지 않는다 — 논리 이름은 version 안에서 유일해 그대로
 * 그 model 이다.
 */
@ExtendWith(MockitoExtension.class)
class SlCascadeSameTableNameTest {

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

    private final SemanticExpression onSales =
            createExpression(10L, null, "sales_orders.amt > 0");
    private final SemanticExpression onHr =
            createExpression(11L, null, "hr_orders.amt > 0");
    private final SemanticExpression bare =
            createExpression(12L, null, "orders.amt > 0");
    private final SemanticJoin joinsHr = createJoinFull(20L, VERSION_ID,
            "INNER JOIN hr_orders ON hr_orders.emp_id = emp.id", null);

    private void catalog(SemanticTable... models) {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(models));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(onSales, onHr, bare));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(joinsHr));

        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(onSales.getExpr()), any()))
                .thenReturn(analyzed().columns(col("sales_orders", "amt")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(onHr.getExpr()), any()))
                .thenReturn(analyzed().columns(col("hr_orders", "amt")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(bare.getExpr()), any()))
                .thenReturn(analyzed().columns(col("orders", "amt")).build());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(joinsHr.getExpr()), any()))
                .thenReturn(analyzed().tables("hr_orders")
                        .columns(col("hr_orders", "emp_id"), col("emp", "id")).build());
    }

    private static SemanticTable model(Long id, String name, String schema) {
        return createTableFull(id, VERSION_ID, name, null, null, schema, "orders");
    }

    @Test
    @DisplayName("한 schema 의 테이블을 지워도 다른 schema 의 동명 테이블을 딛는 expression·join 은 남는다")
    void deletingOne_leavesTheOthersDependents() {
        SemanticTable sales = model(1L, "sales_orders", "sales");
        SemanticTable hr = model(2L, "hr_orders", "hr");
        catalog(sales, hr);

        SlCascadeService.InactiveCascadeImpact impact = service.computeImpactForTable(VERSION_ID, sales);

        assertThat(impact.dependentExpressions())
                .as("물리 이름 orders 만 쓴 문장은 어느 schema 의 것인지 모른다 — 지우면 다른 테이블의 것을 걷을 수 있다")
                .containsExactly(onSales);
        assertThat(impact.dependentJoins()).isEmpty();
    }

    @Test
    @DisplayName("한 schema 의 테이블 이름을 바꿔도 다른 schema 의 동명 테이블을 딛는 문장은 고쳐 쓸 목록에 오르지 않는다")
    void renamingOne_leavesTheOthersDependents() {
        SemanticTable sales = model(1L, "sales_orders", "sales");
        SemanticTable hr = model(2L, "hr_orders", "hr");
        catalog(sales, hr);

        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.TABLE, hr, null, "hr_orders");

        assertThat(impact.dependentExpressions()).containsExactly(onHr);
        assertThat(impact.dependentJoins()).containsExactly(joinsHr);
    }

    @Test
    @DisplayName("테이블 이름을 그대로 논리 이름으로 든 model 이 있으면 그 이름은 그 model 이다 — 다른 schema 의 동명 테이블을 지워도 남는다")
    void logicalNameEqualToTableName_belongsToThatTableOnly() {
        // import 기본값: 먼저 가져온 테이블은 논리 이름이 테이블 이름이고, 뒤에 온 동명 테이블은 다른 이름을 받는다.
        SemanticTable first = model(1L, "orders", "sales");
        SemanticTable second = model(2L, "hr_orders", "hr");
        catalog(first, second);

        SlCascadeService.InactiveCascadeImpact secondGone = service.computeImpactForTable(VERSION_ID, second);
        SlCascadeService.InactiveCascadeImpact firstGone = service.computeImpactForTable(VERSION_ID, first);

        assertThat(secondGone.dependentExpressions()).containsExactly(onHr);
        assertThat(firstGone.dependentExpressions()).containsExactly(bare);
    }
}
