package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue.IssueType;
import com.daquv.quvi.dto.sl.ValidationIssue.Severity;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
 * Purpose: invariant — 소스를 가로지르는 expression·join 은 저장되지 않는다.
 *
 * <p>{@code expr} 은 붙여넣는 SQL fragment 라 어느 엔진 하나에 그대로 붙는다. 참조가 소스를
 * 가로지르면 붙을 자리가 어느 엔진에도 없고, 저장을 허용하면 그 fragment 는 프롬프트에 실린 뒤
 * 실행에서만 터진다 — 비용을 무는 사람이 등록한 운영자가 아니라 질의한 사용자가 된다.
 *
 * <p>저장 관문을 지나지 않는 경로(merge·JSON import)가 들여온 것은 version 검증이 같은 판정으로 알린다.
 *
 * Rule: SL-I31, SL-I74
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("소스 걸침 거부 — 한 문장은 한 소스 안에서만 성립한다")
class CrossSourceExprRejectionTest {

    private static final Long VERSION_ID = 1L;
    private static final Long SOURCE_A = 10L;
    private static final Long SOURCE_B = 20L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private SemanticContexts semanticContexts;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks private SlValidationService service;

    @Test
    @DisplayName("소스 둘의 model 을 참조하는 expression 은 저장이 막힌다")
    void expressionSpanningTwoSources_rejected() {
        givenCatalog(SOURCE_A, SOURCE_B);
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed("orders", "amount", "customers", "grade"));

        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION_ID, "orders.amount * customers.grade"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("서로 다른 소스");
    }

    @Test
    @DisplayName("소스 둘을 잇는 join 은 저장이 막힌다")
    void joinSpanningTwoSources_rejected() {
        givenCatalog(SOURCE_A, SOURCE_B);
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed("orders", "amount", "customers", "grade"));

        assertThatThrownBy(() -> service.validateJoinExpr(VERSION_ID, "JOIN customers ON ..."))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("서로 다른 소스");
    }

    @Test
    @DisplayName("같은 소스 안이면 통과한다 — 소스가 하나뿐인 배포에서 이 검사는 아무것도 막지 않는다")
    void sameSource_passes() {
        givenCatalog(SOURCE_A, SOURCE_A);
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed("orders", "amount", "customers", "grade"));

        assertThatCode(() -> service.validateExpressionExpr(VERSION_ID, "orders.amount * customers.grade"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("서브쿼리 FROM 이 다른 소스의 테이블을 읽는 expression 도 저장이 막힌다")
    void expressionReadingOtherSourceInSubquery_rejected() {
        givenCatalog(SOURCE_A, SOURCE_B);
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(AnalysisFixtures.analyzed()
                        .columns(AnalysisFixtures.col("orders", "amount"), AnalysisFixtures.freeCol(null, "grade"))
                        .tables("customers")
                        .build());

        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION_ID,
                "orders.amount > (SELECT AVG(grade) FROM customers)"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("서로 다른 소스");
    }

    @Test
    @DisplayName("거부 메시지는 어느 model 이 걸쳤는지 이름으로 말한다")
    void rejectionNamesTheTables() {
        givenCatalog(SOURCE_A, SOURCE_B);
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed("orders", "amount", "customers", "grade"));

        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION_ID, "x"))
                .hasMessageContaining("orders")
                .hasMessageContaining("customers");
    }

    @Test
    @DisplayName("저장 관문을 지나지 않고 들어온 소스 걸친 expression 은 version 검증이 ERROR 로 알린다")
    void validateVersion_expressionSpanningTwoSources_reportsError() {
        givenCatalog(SOURCE_A, SOURCE_B);
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of(
                SlTestFixtures.createExpression(20L, "x", "orders.amount * customers.grade")));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed("orders", "amount", "customers", "grade"));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues()).anyMatch(i -> i.getType() == IssueType.EXPRESSION_PARSE_ERROR
                && i.getSeverity() == Severity.ERROR
                && i.getMessage().contains("서로 다른 소스"));
    }

    @Test
    @DisplayName("저장 관문을 지나지 않고 들어온 소스 걸친 join 은 version 검증이 ERROR 로 알린다")
    void validateVersion_joinSpanningTwoSources_reportsError() {
        givenCatalog(SOURCE_A, SOURCE_B);
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of());
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(
                SlTestFixtures.createJoin(30L, "orders", "customers", "amount", "grade")));
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed("orders", "amount", "customers", "grade"));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues()).anyMatch(i -> i.getType() == IssueType.JOIN_PARSE_ERROR
                && i.getSeverity() == Severity.ERROR
                && i.getMessage().contains("서로 다른 소스"));
    }

    @Test
    @DisplayName("version 검증도 같은 소스 안의 expression 은 알리지 않는다")
    void validateVersion_sameSource_noError() {
        givenCatalog(SOURCE_A, SOURCE_A);
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of());
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of(
                SlTestFixtures.createExpression(20L, "x", "orders.amount * customers.grade")));
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any()))
                .thenReturn(analyzed("orders", "amount", "customers", "grade"));

        SlValidationResult result = service.validateVersion(VERSION_ID);

        assertThat(result.getIssues()).noneMatch(i -> i.getType() == IssueType.EXPRESSION_PARSE_ERROR);
    }

    // ===== fixtures =====

    private void givenCatalog(Long ordersSource, Long customersSource) {
        SemanticTable orders = model(1L, "orders", ordersSource);
        SemanticTable customers = model(2L, "customers", customersSource);
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(orders, customers));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(anyLong(), any()))
                .thenReturn(List.of(element(1L, "amount"), element(2L, "grade")));
    }

    private static SemanticTable model(Long tableId, String name, Long universeSourceId) {
        SemanticTable m = SemanticTable.builder()
                .versionId(VERSION_ID)
                .universeSourceId(universeSourceId)
                .name(name)
                .tableName(name)
                .build();
        ReflectionTestUtils.setField(m, "tableId", tableId);
        return m;
    }

    private static SemanticColumn element(Long tableId, String column) {
        return SemanticColumn.builder()
                .versionId(VERSION_ID)
               .tableId(tableId)
                .name(column)
                .column(column)
                .type("number")
                .visibility(ColumnVisibility.INCLUDED)
                .build();
    }

    /** SQL 분석이 돌려주는 references 모양 — 두 (table, column) 참조. */
    private static AnalyzeSqlResult analyzed(String t1, String c1, String t2, String c2) {
        return AnalysisFixtures.analyzed()
                .columns(AnalysisFixtures.col(t1, c1), AnalysisFixtures.col(t2, c2))
                .build();
    }
}
