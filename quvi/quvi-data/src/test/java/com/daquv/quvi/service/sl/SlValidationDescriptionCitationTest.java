package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.dto.sl.ValidationIssue.IssueType;
import com.daquv.quvi.dto.sl.ValidationIssue.Severity;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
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
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — version 검증은 version 의 모든 설명을 훑어 인용 없이 쓴 이름과 가리킬 대상이 없는 인용을 WARN
 *          으로 보인다. 그 경고는 저장을 막는 ERROR 가 아니고, 설명이 어느 자리(테이블·컬럼)에 붙었는지를 함께 준다.
 *
 * Rule: SL-I33, SL-I42, SL-I65
 */
@ExtendWith(MockitoExtension.class)
class SlValidationDescriptionCitationTest {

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

    @Test
    @DisplayName("테이블 설명의 인용 없는 이름은 설명 하나에 한 줄, 컬럼 설명의 깨진 인용은 인용마다 WARN 이다")
    void descriptionCitationIssues_areWarningsWithTheirPlace() {
        SemanticTable contract = createTable(1L, "TB_A", "TB_A");
        contract.update(null, "TB_A 계약을 ICN 으로 TB_B 와 잇는다", null, null, null);
        SemanticTable customer = createTable(2L, "TB_B", "TB_B");
        SemanticColumn icn = createColumn(11L, 1L, "ICN", "ICN");
        icn.setDescription("[[TB_GONE.ICN]] 에서 옮겨 온 값");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(contract, customer));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), anyList()))
                .thenReturn(List.of(icn));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues())
                .extracting(ValidationIssue::getSeverity, ValidationIssue::getType,
                        ValidationIssue::getEntityKind, ValidationIssue::getEntityId, ValidationIssue::getEntityName)
                .containsExactly(
                        tuple(Severity.WARN, IssueType.DESCRIPTION_UNCITED_NAME, "TABLE", 1L, "TB_A"),
                        tuple(Severity.WARN, IssueType.DESCRIPTION_CITATION_BROKEN, "COLUMN", 11L, "TB_A.ICN"));
        assertThat(result.getIssues().get(0).getMessage()).contains("TB_A, ICN, TB_B");
    }

    @Test
    @DisplayName("expr 안 주석의 깨진 인용도 설명처럼 WARN 으로 잡히고, 그 expression 자리에 붙는다")
    void commentInExpr_isCheckedLikeDescription() throws Exception {
        SemanticTable contract = createTable(1L, "TB_A", "TB_A");
        SemanticExpression expr = createExpression(21L, "x", "COUNT(*) /* [[TB_GONE.ICN]] 기준 계좌 수 */");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(contract));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), anyList()))
                .thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of(expr));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(expr.getExpr()), any()))
                .thenReturn(AnalysisFixtures.analyzed().build());

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues())
                .extracting(ValidationIssue::getSeverity, ValidationIssue::getType,
                        ValidationIssue::getEntityKind, ValidationIssue::getEntityId)
                .containsExactly(tuple(Severity.WARN, IssueType.DESCRIPTION_CITATION_BROKEN, "EXPRESSION", 21L));
    }
}
