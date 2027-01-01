package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 기본 소스가 PostgreSQL 인 Universe 에서도 Salesforce 객체를 읽는 Expression 은 SOQL 로 읽혀 참조
 * index 에 오른다. SOQL 의 날짜 낱말({@code THIS_QUARTER}·{@code LAST_N_DAYS:30})은 컬럼이 아니고, 그 Expression 은 그것이
 * 읽는 Salesforce 컬럼의 이름 바꾸기에서 고쳐 쓰이며, 그 Salesforce 객체를 지울 때 함께 영향을 받는다. 같은 Universe 의
 * PostgreSQL Expression 은 그대로 PostgreSQL 로 읽힌다.
 *
 * Rule: SL-I74
 */
@DisplayName("소스가 여럿인 Universe 의 SOQL Expression 은 SOQL 로 index 된다")
class SoqlExpressionIndexedInSoqlTest {

    private static final Long VERSION = 1L;
    private static final Long SALESFORCE = 10L;
    private static final Long POSTGRES = 20L;

    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final SemanticExpressionRepository expressionRepository = mock(SemanticExpressionRepository.class);
    private final SlAnalyzerContext slAnalyzerContext = mock(SlAnalyzerContext.class);
    private final SqlServiceFactory sqlServiceFactory = mock(SqlServiceFactory.class);

    private final ExpressionExprAnalyzer expressionAnalyzer =
            new ExpressionExprAnalyzer(null, sqlServiceFactory, slAnalyzerContext);
    private SlCascadeService cascade;

    private final SemanticTable opportunity = table(1L, "Opportunity", SALESFORCE);
    private final SemanticTable ledger = table(2L, "ledger", POSTGRES);
    private final SemanticColumn closeDate = createColumn(11L, 1L, "CloseDate", "CloseDate");
    private final SemanticColumn amount = createColumn(21L, 2L, "amount", "amount");

    private final SemanticExpression thisQuarter =
            createExpression(31L, VERSION, "이번_분기_마감", "Opportunity.CloseDate = THIS_QUARTER");
    private final SemanticExpression lastThirtyDays =
            createExpression(32L, VERSION, "최근_30일_마감", "Opportunity.CloseDate = LAST_N_DAYS:30");
    private final SemanticExpression ledgerTotal =
            createExpression(33L, VERSION, "원장_합계", "SUM(ledger.amount::numeric)");

    @BeforeEach
    void setUp() {
        // 기본 소스는 PostgreSQL 이다 — Universe 하나의 방언으로 읽으면 SOQL 조각이 PostgreSQL 로 읽힌다.
        when(slAnalyzerContext.dialectsForVersion(VERSION)).thenReturn(List.of("postgres", "soql"));
        when(slAnalyzerContext.resolveDialectForVersion(any())).thenReturn("postgres");
        when(slAnalyzerContext.dialectOfBinding(SALESFORCE)).thenReturn("soql");
        when(slAnalyzerContext.dialectOfBinding(POSTGRES)).thenReturn("postgres");
        when(slAnalyzerContext.tableIndex(VERSION))
                .thenReturn(SemanticIdentityHelper.tableIndex(List.of(opportunity, ledger)));
        when(sqlServiceFactory.createSqlAnalysis(anyLong(), any(), anyString(), any()))
                .thenAnswer(inv -> new SqlAnalysisService(null, inv.getArgument(2)));

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(ledger, opportunity));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(any(), any()))
                .thenReturn(List.of(closeDate, amount));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION))
                .thenReturn(List.of(thisQuarter, lastThirtyDays, ledgerTotal));

        cascade = new SlCascadeService(tableRepository, mock(CustomContextCitations.class), columnRepository,
                expressionRepository, mock(SemanticJoinRepository.class), mock(EvalCaseRepository.class),
                mock(TextStoreService.class), mock(ColumnDescriptionHelper.class),
                new JoinExprAnalyzer(null, sqlServiceFactory, slAnalyzerContext), expressionAnalyzer,
                mock(EvalCaseSqlAnalyzer.class), new SqlIdentifierRewriter(slAnalyzerContext), slAnalyzerContext,
                mock(SemanticAccessRuleRepository.class));
    }

    @Test
    @DisplayName("참조 index 에서 SOQL 날짜 낱말은 컬럼이 아니고, Salesforce 컬럼만 참조로 남는다")
    void dateLiteralsAreNotColumns() {
        Map<String, ExprReferences> index = expressionAnalyzer.analyzeReferences(VERSION,
                List.of(thisQuarter.getExpr(), lastThirtyDays.getExpr(), ledgerTotal.getExpr()), null);

        assertThat(index.get(thisQuarter.getExpr()).columns())
                .containsExactly(new ColumnRef("Opportunity", "CloseDate"));
        assertThat(index.get(lastThirtyDays.getExpr()).columns())
                .containsExactly(new ColumnRef("Opportunity", "CloseDate"));
        assertThat(index.get(ledgerTotal.getExpr()).columns()).containsExactly(new ColumnRef("ledger", "amount"));
    }

    @Test
    @DisplayName("Reference 그래프에서 SOQL Expression 은 그것이 읽는 Salesforce 컬럼을 센다")
    void referenceGraphCountsTheSalesforceColumn() {
        var graph = cascade.computeReferenceGraph(VERSION);

        assertThat(graph.getExpressions().get(lastThirtyDays.getExpressionId()).getColumnIds())
                .containsExactly(closeDate.getColumnId());
        assertThat(graph.getColumns().get(closeDate.getColumnId()).getExprCount()).isEqualTo(2);
        assertThat(graph.getColumns().get(amount.getColumnId()).getExprCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Salesforce 객체를 지우면 그것을 읽는 SOQL Expression 이 영향 목록에 오르고, 다른 소스의 Expression 은 오르지 않는다")
    void deletingTheObjectReachesItsSoqlExpressions() {
        SlCascadeService.InactiveCascadeImpact impact = cascade.computeImpactForTable(VERSION, opportunity);

        assertThat(impact.dependentExpressions()).containsExactlyInAnyOrder(thisQuarter, lastThirtyDays);
        assertThat(impact.unanalyzed().isEmpty()).isTrue();
    }

    @Test
    @DisplayName("Salesforce 컬럼 이름을 바꾸면 SOQL Expression 이 SOQL 로 고쳐 쓰이고 날짜 낱말은 그대로다")
    void renamingTheColumnRewritesTheSoqlExpression() {
        SlCascadeService.RenameCascadeImpact impact = cascade.computeRenameImpact(
                VERSION, SlCascadeService.RenameKind.COLUMN, opportunity, closeDate, "CloseDate");

        assertThat(impact.dependentExpressions()).containsExactlyInAnyOrder(thisQuarter, lastThirtyDays);

        cascade.executeRenameCascade(impact, "ClosedOn");

        assertThat(thisQuarter.getExpr()).isEqualTo("Opportunity.ClosedOn = THIS_QUARTER");
        assertThat(lastThirtyDays.getExpr()).isEqualTo("Opportunity.ClosedOn = LAST_N_DAYS:30");
        assertThat(ledgerTotal.getExpr()).isEqualTo("SUM(ledger.amount::numeric)");
    }

    private static SemanticTable table(Long tableId, String name, Long binding) {
        SemanticTable table = SemanticTable.builder().versionId(VERSION).universeSourceId(binding).name(name)
                .tableName(name).build();
        ReflectionTestUtils.setField(table, "tableId", tableId);
        return table;
    }
}
