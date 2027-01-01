package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoin;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 검증 issue 의 분석 실패는 서버 사건이면 정해진 문구와 오류 ID 만 싣고 분석기가 이어 붙인 원문을
 *          싣지 않는다. 분석 거절(4xx)은 분석기의 문장 그대로 둔다.
 *
 * Rule: SS-I9
 */
@ExtendWith(MockitoExtension.class)
class SlValidationAnalysisFailureWordingTest {

    private static final String REQUEST_ID = "req-validation-1";
    private static final String RAW = "ORA-00942: table or view does not exist at 10.0.0.5";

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

    @BeforeEach
    void putRequestId() {
        MDC.put("requestId", REQUEST_ID);
    }

    @AfterEach
    void clearRequestId() {
        MDC.remove("requestId");
    }

    private static BusinessException serverIncident(String subject) {
        return new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                subject + " 분석 실패: " + RAW, new IllegalStateException(RAW));
    }

    private void stubCatalog() {
        SemanticTable table = createTable(1L, "Orders", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(table));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), eq(List.of(1L))))
                .thenReturn(List.of());
    }

    private static ValidationIssue analysisFailed(SlValidationResult result) {
        return result.getIssues().stream()
                .filter(i -> i.getType() == ValidationIssue.IssueType.ANALYSIS_FAILED)
                .findFirst().orElseThrow();
    }

    @Test
    @DisplayName("Join·Expression 분석의 서버 사건은 원문 대신 정해진 문구와 요청의 오류 ID 를 싣는다")
    void versionValidation_serverIncident_showsFixedWordingAndErrorId() {
        stubCatalog();
        var join = createJoin(10L, "Orders", "Customers", "cust_id", "id");
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(join));
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(join.getExpr()), any())).thenThrow(serverIncident("Join expr"));
        var expression = createExpression(20L, "total", "SUM(Orders.amount)");
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of(expression));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq("SUM(Orders.amount)"), any()))
                .thenThrow(serverIncident("Expression expr"));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        List<ValidationIssue> failed = result.getIssues().stream()
                .filter(i -> i.getType() == ValidationIssue.IssueType.ANALYSIS_FAILED)
                .toList();
        assertThat(failed).extracting(ValidationIssue::getMessage).containsExactlyInAnyOrder(
                "Join expr 분석 실패 (오류 ID: " + REQUEST_ID + ")",
                "Expression expr 분석 실패 (오류 ID: " + REQUEST_ID + ")");
    }

    @Test
    @DisplayName("Eval Case gold SQL 분석의 서버 사건도 원문 대신 정해진 문구와 오류 ID 를 싣는다")
    void testValidation_serverIncident_showsFixedWordingAndErrorId() {
        stubEvalCase("SELECT amount FROM Orders");
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq("SELECT amount FROM Orders"), any()))
                .thenThrow(serverIncident("Test goldSql"));

        ValidationIssue issue = analysisFailed(service.validateTests(VERSION_ID));

        assertThat(issue.getMessage())
                .isEqualTo("Test goldSql 분석 실패 (오류 ID: " + REQUEST_ID + ")")
                .doesNotContain(RAW);
    }

    @Test
    @DisplayName("분석 거절(4xx)은 분석기의 문장 그대로 두고 오류 ID 를 붙이지 않는다")
    void testValidation_refusal_keepsAnalyzerSentence() {
        stubEvalCase("SELECT amount FROM Orders");
        when(evalCaseSqlAnalyzer.analyzeWith(eq(VERSION_ID), eq("SELECT amount FROM Orders"), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "SQL 이 비어 있습니다."));

        ValidationIssue issue = analysisFailed(service.validateTests(VERSION_ID));

        assertThat(issue.getMessage()).isEqualTo("Test goldSql 분석 실패: SQL 이 비어 있습니다.");
    }

    private void stubEvalCase(String goldSql) {
        stubCatalog();
        EvalCase test = EvalCase.builder().id(7).universeId(1L).versionId(VERSION_ID).build();
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenReturn(List.of(test));
        when(textStoreService.readBatchMultiField(eq(TextStoreEntityType.EVAL_CASE), any(), any()))
                .thenReturn(Map.of("7", Map.of("goldSql", goldSql, "inputQuestion", "주문 금액")));
    }
}
