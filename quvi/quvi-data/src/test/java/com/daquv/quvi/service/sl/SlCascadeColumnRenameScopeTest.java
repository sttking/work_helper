package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — element rename 은 영향 목록에 올린 본문을 실제로 고쳐 쓴다. 본문이 그 model 을 별칭이나
 *          물리 테이블 이름으로 한정했어도 그 토큰이 새 이름이 되고, 다른 model 의 같은 이름 컬럼은 그대로다.
 *
 * Rule: SL-I38
 */
@DisplayName("element rename — 영향 목록에 오른 본문은 별칭·물리 테이블 이름으로 한정한 토큰까지 고쳐진다")
class SlCascadeColumnRenameScopeTest {

    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final SemanticJoinRepository joinRepository = mock(SemanticJoinRepository.class);
    private final JoinExprAnalyzer joinExprAnalyzer = mock(JoinExprAnalyzer.class);
    private final SlAnalyzerContext slAnalyzerContext = mock(SlAnalyzerContext.class);

    private SlCascadeService service;

    private final SemanticTable orders = createTable(1L, "orders", "TB_ORD");
    private final SemanticTable customers = createTable(2L, "customers", "TB_CUST");
    private final SemanticColumn amount = createColumn(11L, 1L, "amt_w", "AMT");

    private final SemanticJoin byAlias = createJoinFull(20L, VERSION_ID,
            "LEFT JOIN orders o ON o.amt_w = customers.amt_w", null);
    private final SemanticJoin byPhysicalName = createJoinFull(21L, VERSION_ID,
            "INNER JOIN TB_ORD ON TB_ORD.amt_w = customers.amt_w", null);

    @BeforeEach
    void setUp() {
        service = new SlCascadeService(tableRepository, mock(CustomContextCitations.class),
                columnRepository, mock(SemanticExpressionRepository.class), joinRepository,
                mock(EvalCaseRepository.class), mock(TextStoreService.class),
                mock(ColumnDescriptionHelper.class), joinExprAnalyzer, mock(ExpressionExprAnalyzer.class),
                mock(EvalCaseSqlAnalyzer.class), new SqlIdentifierRewriter(slAnalyzerContext), slAnalyzerContext,
                mock(SemanticAccessRuleRepository.class));

        when(slAnalyzerContext.resolveDialectForVersion(any())).thenReturn("postgres");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(customers, orders));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(byAlias, byPhysicalName));
        // 분석기는 별칭을 그 테이블로 풀어 돌려준다
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(byAlias.getExpr()), any()))
                .thenReturn(analyzed().tables("orders")
                        .columns(col("orders", "amt_w"), col("customers", "amt_w")).build());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(byPhysicalName.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_ORD")
                        .columns(col("TB_ORD", "amt_w"), col("customers", "amt_w")).build());
    }

    @Test
    @DisplayName("별칭·물리 테이블 이름으로 한정한 본문도 dependent 로 세고, 확인하면 그 토큰을 새 이름으로 고친다")
    void dependentsCountedThroughAliasOrPhysicalNameAreRewritten() {
        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, orders, amount, "amt_w");

        assertThat(impact.dependentJoins()).containsExactly(byAlias, byPhysicalName);

        service.executeRenameCascade(impact, "order_amount");

        assertThat(byAlias.getExpr()).isEqualTo("LEFT JOIN orders o ON o.order_amount = customers.amt_w");
        assertThat(byPhysicalName.getExpr()).isEqualTo("INNER JOIN TB_ORD ON TB_ORD.order_amount = customers.amt_w");
    }

    @Test
    @DisplayName("다른 semantic table 만 읽는 서브쿼리가 한정자 없이 쓴 같은 이름 컬럼은 그대로다")
    void bareColumnOfASubqueryOverAnotherTableIsKept() {
        SemanticJoin bySubquery = createJoinFull(22L, VERSION_ID,
                "LEFT JOIN (SELECT amt_w FROM TB_CUST GROUP BY amt_w) x ON orders.amt_w = x.amt_w", null);
        when(columnRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(amount, createColumn(21L, 2L, "amt_w", "CUST_AMT")));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(bySubquery));
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(bySubquery.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_CUST")
                        .columns(col("orders", "amt_w"), col(null, "amt_w")).build());

        service.executeRenameCascade(service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, orders, amount, "amt_w"), "order_amount");

        assertThat(bySubquery.getExpr()).isEqualTo(
                "LEFT JOIN (SELECT amt_w FROM TB_CUST GROUP BY amt_w) x ON orders.order_amount = x.amt_w");
    }
}
