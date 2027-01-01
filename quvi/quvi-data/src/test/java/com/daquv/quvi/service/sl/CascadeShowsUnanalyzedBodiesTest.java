package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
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

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.unreadable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 참조를 분석하지 못한 expression·join 은(분석이 예외로 끝났든 읽히지 않는 SQL 이라는 결과로
 * 돌아왔든) "아무것도 참조하지 않는 것" 이 아니다. 본문이 대상 이름을
 * 담고 있으면 rename·삭제·EXCLUDED cascade 의 impact 가 비지 않아 preview 에 "분석하지 못한 항목" 으로 보이고, cascade 는
 * 그것을 지우거나 고치지 않는다.
 *
 * Rule: SL-I37
 */
@ExtendWith(MockitoExtension.class)
class CascadeShowsUnanalyzedBodiesTest {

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

    private final SemanticTable orders = createTable(1L, "orders", "orders");
    private final SemanticColumn amount = createColumn(11L, 1L, "amount", "amount");

    private final SemanticExpression brokenNamingTarget =
            createExpression(10L, "broken_total", "SUM(orders.amount) FILTER WHERE (");
    private final SemanticExpression brokenElsewhere =
            createExpression(11L, "broken_other", "COUNT(customers.id) FILTER WHERE (");
    private final SemanticExpression analyzedElsewhere =
            createExpression(12L, "customer_count", "COUNT(customers.id)");
    private final SemanticJoin brokenJoin = createJoinFull(20L, VERSION_ID,
            "LEFT JOIN customers ON customers.id = orders.customer_id AND orders.amount >", null);
    private final SemanticExpression unreadableNamingTarget =
            createExpression(13L, "unreadable_total", "AVG(orders.amount) FILTER WHERE (");
    private final SemanticJoin unreadableJoin = createJoinFull(21L, VERSION_ID,
            "LEFT JOIN regions ON regions.id = orders.region_id AND orders.amount <", null);

    @BeforeEach
    void analyzerFailsOnBrokenBodies() {
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(brokenNamingTarget, brokenElsewhere, analyzedElsewhere, unreadableNamingTarget));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(brokenJoin, unreadableJoin));

        BusinessException parseFailure = new BusinessException(ExceptionMessage.INVALID_INPUT, "parse failed");
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(brokenNamingTarget.getExpr()), any()))
                .thenThrow(parseFailure);
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(brokenElsewhere.getExpr()), any()))
                .thenThrow(parseFailure);
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(analyzedElsewhere.getExpr()), any()))
                .thenReturn(analyzed().tables("customers").columns(col("customers", "id")).build());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(brokenJoin.getExpr()), any()))
                .thenThrow(parseFailure);
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(unreadableNamingTarget.getExpr()), any()))
                .thenReturn(unreadable("parse failed"));
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(unreadableJoin.getExpr()), any()))
                .thenReturn(unreadable("parse failed"));
    }

    @Test
    @DisplayName("Semantic Table rename — 분석하지 못한 본문이 옛 이름을 담으면 impact 가 비지 않고 preview 에 보인다")
    void tableRename_showsUnanalyzedBodiesNamingTheOldName() {
        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.TABLE, orders, null, "orders");

        assertThat(impact.isEmpty()).isFalse();
        assertThat(impact.dependentExpressions()).isEmpty();
        assertThat(impact.dependentJoins()).isEmpty();
        assertThat(impact.unanalyzed().expressions()).containsExactly(brokenNamingTarget, unreadableNamingTarget);
        assertThat(impact.unanalyzed().joins()).containsExactly(brokenJoin, unreadableJoin);

        CascadeDeletePreviewDto preview = service.buildPreview(impact);
        assertThat(preview.getUnanalyzed())
                .extracting(CascadeDeletePreviewDto.DependentEntity::getKind,
                        CascadeDeletePreviewDto.DependentEntity::getName)
                .containsExactly(
                        tuple("EXPRESSION", "broken_total"),
                        tuple("EXPRESSION", "unreadable_total"),
                        tuple("JOIN", "join_20"),
                        tuple("JOIN", "join_21"));
    }

    @Test
    @DisplayName("Semantic Column 삭제·EXCLUDED — 분석하지 못한 본문은 preview 에 남고 cascade 대상에는 들지 않는다")
    void columnRemoval_showsUnanalyzedBodiesWithoutTakingThem() {
        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, orders, List.of(amount));

        assertThat(impact.isEmpty()).isFalse();
        assertThat(impact.dependentExpressions()).isEmpty();
        assertThat(impact.dependentJoins()).isEmpty();
        assertThat(impact.unanalyzed().expressions()).containsExactly(brokenNamingTarget, unreadableNamingTarget);
        assertThat(impact.unanalyzed().joins()).containsExactly(brokenJoin, unreadableJoin);
        assertThat(service.buildPreview(impact).getUnanalyzed()).hasSize(4);
    }

    @Test
    @DisplayName("분석하지 못한 본문이 대상 이름을 담지 않으면 impact 는 그대로 비어 확인 없이 진행된다")
    void unanalyzedBodiesNotNamingTheTarget_leaveImpactEmpty() {
        SemanticColumn unrelated = createColumn(12L, 1L, "shipped_at", "shipped_at");

        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, orders, List.of(unrelated));

        assertThat(impact.isEmpty()).isTrue();
    }
}
