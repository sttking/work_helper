package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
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
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 비활성 column 참조는 WARN 으로 surface 된다 + status cascade
 *          비대칭의 안전망. EXCLUDED 전환은 dependent 를 삭제하지 않고 유지하므로, 숨긴 column 을
 *          참조하는 expression/join 이 stale snippet 으로 prompt 에 샐 수
 *          있다. validateVersion 이 그 참조를 `*_COLUMN_INACTIVE` WARN 으로 surface 하는 것이
 *          "수동 삭제" 운영 결정의 전제 — 이 신호가 없으면 운영자가 정리 대상을 알 수 없다.
 *          column 참조는 semantic table 안에서 물리 column 이 먼저고 semantic name 은 폴백이다 — 숨긴 column 의
 *          물리명을 다른 column 의 같은 semantic name 이 가로채면 WARN 이 사라진다.
 *
 * Rule: SL-I65, SL-A1
 */
@ExtendWith(MockitoExtension.class)
class SlValidationInactiveReferenceTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private SemanticContexts semanticContexts;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks
    private SlValidationService service;

    private AnalyzeSqlResult referencesColumn(String table, String column) {
        return AnalysisFixtures.analyzed().columns(AnalysisFixtures.col(table, column)).build();
    }

    private void stubCatalog(SemanticTable model, SemanticColumn... elements) {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), eq(List.of(model.getTableId()))))
                .thenReturn(List.of(elements));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
    }

    @Test
    @DisplayName("EXCLUDED column 을 참조하는 expression 은 EXPRESSION_COLUMN_INACTIVE WARN 을 낸다")
    void validateVersion_expressionReferencingExcludedColumn_emitsInactiveWarn() throws Exception {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn excluded = createColumn(11L, 1L, "amount",
                ColumnVisibility.EXCLUDED, "number", "amount");
        stubCatalog(model, excluded);

        var expr = createExpression(20L, "x", "SUM(Orders.amount)");
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(expr));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq("SUM(Orders.amount)"), any()))
                .thenReturn(referencesColumn("Orders", "amount"));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues())
                .anyMatch(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_COLUMN_INACTIVE
                        && i.getSeverity() == ValidationIssue.Severity.WARN);
        // 카탈로그에 존재하는 column 이므로 NOT_FOUND 는 나지 않는다.
        assertThat(result.getIssues())
                .noneMatch(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_COLUMN_NOT_FOUND);
    }

    @Test
    @DisplayName("INCLUDED(활성) column 을 참조하는 expression 은 inactive WARN 을 내지 않는다")
    void validateVersion_expressionReferencingActiveColumn_noInactiveWarn() throws Exception {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn included = createColumn(11L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "amount");
        stubCatalog(model, included);

        var expr = createExpression(20L, "x", "SUM(Orders.amount)");
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(expr));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq("SUM(Orders.amount)"), any()))
                .thenReturn(referencesColumn("Orders", "amount"));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues())
                .noneMatch(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_COLUMN_INACTIVE);
    }

    @Test
    @DisplayName("숨긴 column 의 물리명이 다른 column 의 semantic name 과 같으면 물리 column 이 이겨 inactive WARN 을 낸다")
    void validateVersion_physicalColumnOfExcludedWinsOverSameSemanticName() throws Exception {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn excluded = createColumn(11L, 1L, "hidden_amount",
                ColumnVisibility.EXCLUDED, "number", "amount");
        SemanticColumn included = createColumn(12L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "AMT");
        // 목록 순서가 어느 쪽이든 같은 결과여야 한다.
        for (SemanticColumn[] order : new SemanticColumn[][]{{excluded, included}, {included, excluded}}) {
            SlValidationResult result = validateExpressionReferencing(model, order);
            assertThat(result.getIssues())
                    .anyMatch(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_COLUMN_INACTIVE);
        }
    }

    @Test
    @DisplayName("두 column 의 name 과 물리 column 이 서로 맞바뀌어 있어도 물리 column 이 이긴다")
    void validateVersion_swappedNameAndColumn_physicalWins() throws Exception {
        SemanticTable model = createTable(1L, "Orders", "orders");
        SemanticColumn first = createColumn(11L, 1L, "amount",
                ColumnVisibility.INCLUDED, "number", "AMT");
        SemanticColumn second = createColumn(12L, 1L, "AMT",
                ColumnVisibility.EXCLUDED, "number", "amount");

        SlValidationResult result = validateExpressionReferencing(model, first, second);

        assertThat(result.getIssues())
                .anyMatch(i -> i.getType() == ValidationIssue.IssueType.EXPRESSION_COLUMN_INACTIVE);
    }

    private SlValidationResult validateExpressionReferencing(SemanticTable model, SemanticColumn... elements)
            throws Exception {
        stubCatalog(model, elements);
        var expr = createExpression(20L, "x", "SUM(Orders.amount)");
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(expr));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq("SUM(Orders.amount)"), any()))
                .thenReturn(referencesColumn("Orders", "amount"));
        return service.validateVersion(VERSION_ID);
    }
}
