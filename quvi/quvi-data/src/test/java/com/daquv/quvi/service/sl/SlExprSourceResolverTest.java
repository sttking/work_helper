package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.expr.SlExprSourceResolver;
import com.daquv.quvi.service.sl.expr.SlExprWrapper;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 부분 선언에서 expression·join 의 소스는 그 문장이 짚은 semantic table 에서 유도되며,
 * 컬럼 한정자로만 짚은 semantic table 도 짚은 것이다. 분석은 실물 분석기로 돌려 응답 모양에 묶는다.
 *
 * Rule: SL-IIMP6
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SlExprSourceResolverTest {

    private static final Long VERSION_ID = 1L;
    private static final Long SOURCE_A = 10L;
    private static final Long SOURCE_B = 20L;

    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private SlAnalyzerContext slAnalyzerContext;
    @InjectMocks private SlExprSourceResolver resolver;

    private final SqlAnalysisService analyzer = new SqlAnalysisService(null, "postgres");
    private final List<SemanticTable> tables = List.of(
            table("orders", SOURCE_A), table("customers", SOURCE_A), table("ledger", SOURCE_B));

    @BeforeEach
    void setUp() {
        when(expressionExprAnalyzer.analyze(anyLong(), anyString())).thenAnswer(inv ->
                analyzer.analyze(SlExprWrapper.wrapExpression(inv.getArgument(1)), false));
        when(joinExprAnalyzer.analyze(anyLong(), anyString())).thenAnswer(inv ->
                analyzer.analyze(SlExprWrapper.wrapJoin(inv.getArgument(1)), false));
    }

    @Test
    @DisplayName("FROM 없는 expression 은 컬럼 한정자가 짚은 semantic table 의 소스에 산다")
    void expressionNamingTableOnlyAsQualifier_hasThatTablesSource() {
        assertThat(resolver.sourceOfExpression(VERSION_ID, "SUM(orders.amount)", tables)).isEqualTo(SOURCE_A);
        assertThat(resolver.sourceOfExpression(VERSION_ID, "SUM(ledger.amount)", tables)).isEqualTo(SOURCE_B);
    }

    @Test
    @DisplayName("술어만 쓴 join 은 양쪽 한정자가 짚은 semantic table 의 소스에 산다")
    void predicateOnlyJoin_hasItsTablesSource() {
        assertThat(resolver.sourceOfJoin(VERSION_ID, "orders.customer_id = customers.id", tables))
                .isEqualTo(SOURCE_A);
    }

    @Test
    @DisplayName("한정자 없는 식별자만 쓴 expression 은 소스를 유도할 수 없다")
    void unqualifiedExpression_hasNoSource() {
        assertThat(resolver.sourceOfExpression(VERSION_ID, "SUM(amount)", tables)).isNull();
    }

    @Test
    @DisplayName("저장 시점 거부를 뚫고 들어온 소스 횡단 문장은 소스를 유도할 수 없다")
    void crossSourceExpression_hasNoSource() {
        assertThat(resolver.sourceOfExpression(VERSION_ID, "SUM(orders.amount) - SUM(ledger.amount)", tables))
                .isNull();
    }

    private static SemanticTable table(String name, Long universeSourceId) {
        return SemanticTable.builder()
                .versionId(VERSION_ID)
                .universeSourceId(universeSourceId)
                .name(name)
                .tableName(name)
                .build();
    }
}
