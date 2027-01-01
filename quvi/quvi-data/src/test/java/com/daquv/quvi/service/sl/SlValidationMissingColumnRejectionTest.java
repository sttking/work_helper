package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 한정된(qualified) 참조가 알려진 model 의 없는 column 을 가리키면 join /
 *          expression 저장이 거부된다. 반대로 판정 근거가 없는 참조(한정자 없는 bare 식별자,
 *          element 가 한 건도 없는 model)는 거부하지 않는다.
 *
 * <p>join `expr` 은 agent 가 읽는 schema 블록의 joins 항목에 한 줄 그대로 실리므로, 틀린 참조를
 * 통과시키면 agent 가 그것을 유효한 예시로 받는다. "한정한 만큼만 검증받는다" 는 이 거부 규칙의 경계다.
 *
 * Rule: SL-I22, SL-I65
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("없는 column 거부 — 한정한 만큼만 검증받는다")
class SlValidationMissingColumnRejectionTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private SemanticContexts semanticContexts;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks private SlValidationService service;

    @Test
    @DisplayName("join expr 이 아는 model 의 없는 column 을 한정 참조하면 저장이 막힌다")
    void joinExprWithQualifiedMissingColumn_rejected() {
        givenCatalogWithAmount();
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(qualified("orders", "amont")));

        assertThatThrownBy(() -> service.validateJoinExpr(
                VERSION_ID, "JOIN orders ON orders.amont = customers.id"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("orders.amont");
    }

    @Test
    @DisplayName("expression expr 도 같은 규칙으로 막힌다")
    void expressionExprWithQualifiedMissingColumn_rejected() {
        givenCatalogWithAmount();
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(qualified("orders", "amont")));

        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION_ID, "SUM(orders.amont)"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("orders.amont");
    }

    @Test
    @DisplayName("같은 참조를 validateVersion 은 ERROR 로 집계한다 — version 검증과 저장 관문이 같은 판정을 쓴다")
    void validateVersion_aggregatesAsError() {
        givenCatalogWithAmount();
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(createJoinFull(3L, VERSION_ID,
                        "JOIN orders ON orders.amont = customers.id", null)));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(qualified("orders", "amont")));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getErrorCount()).isEqualTo(1);
        assertThat(result.getIssues())
                .anyMatch(i -> i.getType() == ValidationIssue.IssueType.JOIN_COLUMN_NOT_FOUND
                        && i.getSeverity() == ValidationIssue.Severity.ERROR);
    }

    @Test
    @DisplayName("한정자 없는 bare 식별자는 소속 model 을 알 수 없어 거부하지 않는다")
    void bareIdentifier_passes() {
        givenCatalogWithAmount();
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(bare("amont")));

        assertThatCode(() -> service.validateExpressionExpr(VERSION_ID, "SUM(amont)"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("element 가 한 건도 없는 model 은 판정 근거가 없어 거부하지 않는다")
    void tableWithoutColumns_passes() {
        SemanticTable shell = createTable(1L, "orders", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(shell));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any())).thenReturn(List.of());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(qualified("orders", "id")));

        assertThatCode(() -> service.validateJoinExpr(
                VERSION_ID, "JOIN orders ON orders.id = customers.order_id"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("model 은 철자의 대소문자와 무관하게 풀린다 — FROM orders 로 부른 model ORDERS 의 있는 column 은 통과한다")
    void modelReferencedInOtherCase_resolves() {
        givenUpperCaseCatalogWithAmount();
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(qualified("orders", "amount")));

        assertThatCode(() -> service.validateExpressionExpr(VERSION_ID, "SUM(orders.amount)"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("대소문자가 다른 철자로 부른 model 의 없는 column 은 model 이 아니라 column 이 없다고 막힌다")
    void missingColumnOnModelReferencedInOtherCase_rejectedAsColumnNotFound() {
        givenUpperCaseCatalogWithAmount();
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(createJoinFull(3L, VERSION_ID,
                        "JOIN orders ON orders.amont = customers.id", null)));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(qualified("orders", "amont")));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues())
                .filteredOn(i -> i.getSeverity() == ValidationIssue.Severity.ERROR)
                .extracting(ValidationIssue::getType)
                .containsExactly(ValidationIssue.IssueType.JOIN_COLUMN_NOT_FOUND);
    }

    @Test
    @DisplayName("카탈로그에 없는 테이블을 한정자 없는 컬럼으로만 읽는 expression 도 저장이 막힌다")
    void expressionReadingUnknownTableThroughBareColumnsOnly_rejected() {
        givenCatalogWithAmount();
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(AnalysisFixtures.analyzed()
                        .tables("x_dummy_t", "orders", "refunds")
                        .columns(bare("refund_amt")).build());

        assertThatThrownBy(() -> service.validateExpressionExpr(
                VERSION_ID, "(SELECT MAX(refund_amt) FROM refunds)"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("unknown Semantic Table 'refunds'");
    }

    @Test
    @DisplayName("DUAL 과 적재 이름은 카탈로그에 없어도 테이블 목록 대조에서 막지 않는다")
    void dualAndLoadedNames_pass() {
        givenCatalogWithAmount();
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(AnalysisFixtures.analyzed()
                        .tables("x_dummy_t", "orders", "DUAL", "federation_orders")
                        .columns(bare("amount")).build());

        assertThatCode(() -> service.validateExpressionExpr(
                VERSION_ID, "(SELECT MAX(amount) FROM federation_orders CROSS JOIN DUAL)"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("같은 테이블 참조를 validateVersion 은 EXPRESSION_TABLE_NOT_FOUND ERROR 로 한 번만 집계한다")
    void validateVersion_aggregatesTableOnlyReferenceOnce() {
        givenCatalogWithAmount();
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(createExpression(5L, VERSION_ID, "refund_max",
                        "(SELECT MAX(refunds.refund_amt) FROM refunds)")));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(AnalysisFixtures.analyzed()
                        .tables("refunds").columns(qualified("refunds", "refund_amt")).build());

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues())
                .extracting(ValidationIssue::getType, ValidationIssue::getSeverity)
                .containsExactly(tuple(
                        ValidationIssue.IssueType.EXPRESSION_TABLE_NOT_FOUND, ValidationIssue.Severity.ERROR));
    }

    @Test
    @DisplayName("한정자를 든 semantic table 이 둘 이상이면 어느 semantic table 인지 정할 수 없어 막힌다")
    void qualifierMatchingTwoTables_rejected() {
        SemanticTable first = createTable(1L, "orders_a", "orders");
        SemanticTable second = createTable(2L, "orders_b", "ORDERS");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(first, second));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any())).thenReturn(List.of(
                createColumn(11L, 1L, "amount", "amount"), createColumn(21L, 2L, "amount", "amount")));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed(qualified("orders", "amount")));

        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION_ID, "SUM(orders.amount)"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("more than one semantic table");
    }

    @Test
    @DisplayName("바깥 쿼리의 correlated alias 아래 어디에도 없는 column 은 저장을 막지 않고 version 검증에 WARN 으로만 잡힌다")
    void correlatedAliasMissingColumn_warnsOnly() {
        givenCatalogWithAmount();
        String expr = "JOIN orders ON orders.amount = o.amont";
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(createJoinFull(3L, VERSION_ID, expr, null)));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of());
        AnalyzeSqlResult outerAlias = analyzed(qualified("orders", "amount"), AnalysisFixtures.freeCol("o", "amont"));
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any())).thenReturn(outerAlias);

        assertThatCode(() -> service.validateJoinExpr(VERSION_ID, expr)).doesNotThrowAnyException();
        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getErrorCount()).isZero();
        assertThat(result.getIssues())
                .extracting(ValidationIssue::getType, ValidationIssue::getSeverity)
                .containsExactly(tuple(
                        ValidationIssue.IssueType.JOIN_COLUMN_NOT_FOUND, ValidationIssue.Severity.WARN));
    }

    @Test
    @DisplayName("파싱되지 않는 join expr 은 저장이 막히고, 이미 저장된 것은 version 검증이 ERROR 로 잡는다")
    void unparsableJoinExpr_rejectedAndAggregatedAsError() {
        givenCatalogWithAmount();
        String expr = "JOIN orders ON";
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(createJoinFull(3L, VERSION_ID, expr, null)));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of());
        AnalyzeSqlResult unreadable = AnalysisFixtures.unreadable("unexpected end of input");
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any())).thenReturn(unreadable);

        assertThatThrownBy(() -> service.validateJoinExpr(VERSION_ID, expr))
                .isInstanceOf(BusinessException.class);
        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues())
                .extracting(ValidationIssue::getType, ValidationIssue::getSeverity)
                .containsExactly(tuple(
                        ValidationIssue.IssueType.JOIN_PARSE_ERROR, ValidationIssue.Severity.ERROR));
    }

    // ===== fixtures =====

    /** semantic table `orders` 에 column `amount` 하나만 등록된 카탈로그. `amont` 는 오타 참조다. */
    private void givenCatalogWithAmount() {
        SemanticTable orders = createTable(1L, "orders", "orders");
        SemanticColumn amount = createColumn(11L, 1L, "amount", "amount");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any())).thenReturn(List.of(amount));
    }

    /** {@link #givenCatalogWithAmount} 와 같되 semantic table 이름·테이블명이 대문자다. */
    private void givenUpperCaseCatalogWithAmount() {
        SemanticTable orders = createTable(1L, "ORDERS", "ORDERS");
        SemanticColumn amount = createColumn(11L, 1L, "amount", "amount");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any())).thenReturn(List.of(amount));
    }

    private static SqlReferences.ColumnRef qualified(String table, String column) {
        return AnalysisFixtures.col(table, column);
    }

    private static SqlReferences.ColumnRef bare(String column) {
        return AnalysisFixtures.col(null, column);
    }

    private static AnalyzeSqlResult analyzed(SqlReferences.ColumnRef... columns) {
        return AnalysisFixtures.analyzed().columns(columns).build();
    }
}
