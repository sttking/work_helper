package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Salesforce semantic table 의 Join·Expression 은 SOQL 로 판정해 저장한다. Universe 의 기본 소스가 다른
 * 방언이어도 조각이 짚은 테이블의 소스 방언으로 읽는다. SOQL 에는 JOIN 이 없어 Join 은 이유와 함께 거절되고(부모는 관계 경로로
 * 읽는다), Expression 은 SOQL 에 없는 것(사칙연산·CASE·CAST·SOQL 이 모르는 함수)을 쓰면 무엇이 없는지와 SOQL 이 받는 함수를 말하며 거절된다. Salesforce
 * 객체와 다른 DB Source 의 테이블을 잇는 조각은 소스를 넘나드는 조각으로 거절된다.
 *
 * Rule: SL-I31, SL-I74
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Salesforce semantic table 의 Join·Expression 저장")
class SoqlJoinExpressionSaveTest {

    private static final Long VERSION = 1L;
    private static final Long SALESFORCE = 10L;
    private static final Long POSTGRES = 20L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private SemanticContexts semanticContexts;
    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks private SlValidationService service;

    @BeforeEach
    void catalog() {
        // 기본 소스는 PostgreSQL 이다 — 그 방언으로 읽으면 SOQL 에 없는 것이 통과한다.
        when(slAnalyzerContext.dialectsForVersion(VERSION)).thenReturn(List.of("postgres", "soql"));
        when(slAnalyzerContext.resolveDialectForVersion(VERSION)).thenReturn("postgres");
        when(slAnalyzerContext.dialectOfBinding(SALESFORCE)).thenReturn("soql");
        when(slAnalyzerContext.dialectOfBinding(POSTGRES)).thenReturn("postgres");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                table(1L, "Opportunity", SALESFORCE), table(2L, "Account", SALESFORCE), table(3L, "ledger", POSTGRES)));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any())).thenReturn(List.of(
                column(1L, "Amount"), column(1L, "AccountId"), column(1L, "CloseDate"), column(1L, "StageName"),
                column(2L, "Id"), column(3L, "account_no")));
    }

    private void expressionReads(String table, String column) {
        AnalyzeSqlResult result = AnalysisFixtures.analyzed().columns(AnalysisFixtures.col(table, column)).build();
        when(expressionExprAnalyzer.analyzeIn(eq(VERSION), any(), any(), any())).thenReturn(result);
        when(expressionExprAnalyzer.analyze(eq(VERSION), any(), any())).thenReturn(result);
    }

    private void joinReads(String t1, String c1, String t2, String c2) {
        AnalyzeSqlResult result = AnalysisFixtures.analyzed()
                .columns(AnalysisFixtures.col(t1, c1), AnalysisFixtures.col(t2, c2)).build();
        when(joinExprAnalyzer.analyzeIn(eq(VERSION), any(), any(), any())).thenReturn(result);
        when(joinExprAnalyzer.analyze(eq(VERSION), any(), any())).thenReturn(result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUM(Opportunity.Amount)", "Opportunity.CloseDate = THIS_QUARTER",
            "CALENDAR_YEAR(Opportunity.CloseDate)", "toLabel(Opportunity.StageName)"})
    @DisplayName("SOQL 로 돌 수 있는 Expression 은 저장된다")
    void soqlExpressionIsSaved(String expr) {
        expressionReads("Opportunity", "Amount");

        assertThatCode(() -> service.validateExpressionExpr(VERSION, expr)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("기본 소스가 PostgreSQL 이어도 Salesforce 객체를 짚은 Expression 은 SOQL 로 판정한다 — 사칙연산은 거절")
    void expressionIsJudgedInItsSourcesDialect() {
        expressionReads("Opportunity", "Amount");

        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION, "Opportunity.Amount * 2"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SOQL 에는 사칙연산")
                .hasMessageContaining("SOQL 이 받는 함수는");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CASE WHEN Opportunity.Amount > 0 THEN 1 ELSE 0 END", "COALESCE(Opportunity.Amount, 0)",
            "CAST(Opportunity.Amount AS VARCHAR)", "FIELDS(ALL)"})
    @DisplayName("SOQL 에 없는 CASE·함수·CAST 를 쓴 Expression 은 무엇이 없는지 말하며 거절된다 — 범위로 읽는 FIELDS 도 같다")
    void expressionUsingWhatSoqlLacksIsRefused(String expr) {
        expressionReads("Opportunity", "Amount");

        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION, expr))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SOQL 에는")
                .hasMessageContaining("SOQL 이 받는 함수는");
    }

    @Test
    @DisplayName("Salesforce 객체 둘을 잇는 Join 은 거절된다 — 부모는 관계 경로로 읽는다")
    void joinBetweenSalesforceObjectsIsRefused() {
        joinReads("Opportunity", "AccountId", "Account", "Id");

        assertThatThrownBy(() -> service.validateJoinExpr(VERSION, "JOIN Account ON Opportunity.AccountId = Account.Id"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("JOIN 이 없어")
                .hasMessageContaining("관계 경로");
    }

    @Test
    @DisplayName("Salesforce 객체와 다른 DB Source 의 테이블을 잇는 Join 은 소스를 넘나드는 조각으로 거절된다")
    void joinAcrossSourcesIsRefusedAsCrossSource() {
        joinReads("Opportunity", "AccountId", "ledger", "account_no");

        assertThatThrownBy(() -> service.validateJoinExpr(VERSION, "JOIN ledger ON Opportunity.AccountId = ledger.account_no"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("서로 다른 소스");
    }

    @Test
    @DisplayName("다른 방언에서는 그 판정이 걸리지 않는다")
    void otherDialectsAreUnrestricted() {
        assertThat(ExprDialectLimits.problem("CASE WHEN a > 0 THEN a * 2 ELSE COALESCE(b, 0) END",
                Dialect.of("postgres"), false)).isNull();
        assertThat(ExprDialectLimits.problem("JOIN b ON a.id = b.id", Dialect.of("postgres"), true)).isNull();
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
