package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.dto.sl.ValidationIssue.IssueType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 짚은 테이블이 모두 한 소스에 사는데 그 소스의 방언이 읽지 못하는 조각은, 기본 소스의 방언이 읽더라도
 * 저장되지 않고 version 검증이 알린다. 분석기는 진짜다 — 어느 방언이 무엇을 읽지 못하는지가 이 판정의 입력이다.
 *
 * Rule: SL-I74
 */
@DisplayName("소스의 방언이 읽지 못하는 Join·Expression 은 기본 방언이 읽어도 거절된다")
class SoqlUnparsableExprRefusedTest {

    private static final Long VERSION = 1L;
    private static final Long SALESFORCE = 10L;
    private static final Long POSTGRES = 20L;
    private static final Long ORACLE = 30L;
    private static final String CASE = "CASE WHEN Opportunity.Amount > 0 THEN 1 ELSE 0 END";
    private static final String JOIN = "JOIN Account ON Opportunity.AccountId = Account.Id";

    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final SemanticJoinRepository joinRepository = mock(SemanticJoinRepository.class);
    private final SemanticExpressionRepository expressionRepository = mock(SemanticExpressionRepository.class);
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer = mock(EvalCaseSqlAnalyzer.class);
    private final SlAnalyzerContext slAnalyzerContext = mock(SlAnalyzerContext.class);
    private final SqlServiceFactory sqlServiceFactory = mock(SqlServiceFactory.class);

    private final SlValidationService service = new SlValidationService(tableRepository, columnRepository,
            joinRepository, expressionRepository, mock(EvalCaseRepository.class), mock(TextStoreService.class),
            new JoinExprAnalyzer(null, sqlServiceFactory, slAnalyzerContext), mock(CustomContextCitations.class),
            new ExpressionExprAnalyzer(null, sqlServiceFactory, slAnalyzerContext), evalCaseSqlAnalyzer,
            mock(UniverseService.class), slAnalyzerContext, mock(ColumnDescriptionHelper.class),
            mock(SemanticContexts.class));

    @BeforeEach
    void catalog() {
        when(slAnalyzerContext.dialectsForVersion(VERSION)).thenReturn(List.of("postgres", "soql", "oracle"));
        when(slAnalyzerContext.resolveDialectForVersion(VERSION)).thenReturn("postgres");
        when(slAnalyzerContext.dialectOfBinding(SALESFORCE)).thenReturn("soql");
        when(slAnalyzerContext.dialectOfBinding(POSTGRES)).thenReturn("postgres");
        when(slAnalyzerContext.dialectOfBinding(ORACLE)).thenReturn("oracle");
        when(sqlServiceFactory.createSqlAnalysis(anyLong(), any(), anyString(), any()))
                .thenAnswer(inv -> new SqlAnalysisService(null, inv.getArgument(2)));
        when(evalCaseSqlAnalyzer.createShared(VERSION)).thenReturn(new SqlAnalysisService(null, "postgres"));
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                table(1L, "Opportunity", SALESFORCE), table(2L, "Account", SALESFORCE),
                table(3L, "ledger", POSTGRES), table(4L, "orders", ORACLE)));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any())).thenReturn(List.of(
                column(1L, "Amount"), column(1L, "AccountId"), column(1L, "StageName"), column(2L, "Id"),
                column(3L, "amount"), column(4L, "amount")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            CASE + "; CASE",
            "CAST(Opportunity.Amount AS VARCHAR); CAST",
            "Opportunity.StageName || 'x'; 문자열 잇기",
            "SUM(Opportunity.Amount) OVER (PARTITION BY Opportunity.StageName); OVER"})
    @DisplayName("Salesforce 객체의 Expression 이 SOQL 에 없는 것을 쓰면 무엇이 없는지 말하며 저장이 거절된다")
    void salesforceExpressionIsRefused(String expr, String missing) {
        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION, expr))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SOQL 에는")
                .hasMessageContaining(missing)
                .hasMessageContaining("SOQL 이 받는 함수는");
    }

    @Test
    @DisplayName("Salesforce 객체끼리의 Join 은 관계 경로를 말하며 저장이 거절된다")
    void salesforceJoinIsRefused() {
        assertThatThrownBy(() -> service.validateJoinExpr(VERSION, JOIN))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("관계 경로");
    }

    @Test
    @DisplayName("SOQL 이 아닌 소스도 같다 — Oracle 테이블의 조각을 Oracle 이 읽지 못하면 거절된다")
    void unparsableInAnotherSourceIsRefused() {
        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION, "orders.amount ~* 'x'"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ORACLE 로 읽을 수 없습니다");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CASE WHEN ledger.amount > 0 THEN 1 ELSE 0 END", "SUM(ledger.amount::numeric)",
            "CASE WHEN orders.amount > 0 THEN 1 ELSE 0 END", "SUM(Opportunity.Amount)"})
    @DisplayName("그 소스의 방언이 읽는 Expression 은 저장된다")
    void readableExpressionIsSaved(String expr) {
        assertThatCode(() -> service.validateExpressionExpr(VERSION, expr)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("저장 관문을 지나지 않고 들어온 것은 version 검증이 같은 까닭으로 알린다")
    void versionValidationReportsThem() {
        SemanticJoin join = SlTestFixtures.createJoin(30L, "Opportunity", "Account", "AccountId", "Id");
        join.setExpr(JOIN);
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(join));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION))
                .thenReturn(List.of(SlTestFixtures.createExpression(20L, VERSION, "양수_여부", CASE)));

        List<ValidationIssue> issues = service.validateVersion(VERSION).getIssues();

        assertThat(issues).anyMatch(i -> i.getType() == IssueType.EXPRESSION_PARSE_ERROR
                && i.getMessage().contains("SOQL 에는 CASE"));
        assertThat(issues).anyMatch(i -> i.getType() == IssueType.JOIN_PARSE_ERROR
                && i.getMessage().contains("관계 경로"));
    }

    private static SemanticTable table(Long tableId, String name, Long binding) {
        SemanticTable table = SemanticTable.builder().versionId(VERSION).universeSourceId(binding).name(name)
                .tableName(name).build();
        ReflectionTestUtils.setField(table, "tableId", tableId);
        return table;
    }

    private static SemanticColumn column(Long tableId, String name) {
        return SemanticColumn.builder().versionId(VERSION).tableId(tableId).name(name).column(name).type("varchar")
                .visibility(ColumnVisibility.INCLUDED).build();
    }
}
