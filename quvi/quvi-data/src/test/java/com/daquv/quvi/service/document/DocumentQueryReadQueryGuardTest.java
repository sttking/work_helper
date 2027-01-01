package com.daquv.quvi.service.document;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.sqlast.dialect.Dialect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 의 열거·본문·계약 판정 읽기도 고객 DB 로 나가기 전에 그 읽기가 실제로 도는 DB Source 의
 * Query Guard 판정을 받는다. 판정 대상은 시스템이 덧씌운 바깥 SELECT 까지 포함한 실제 실행문이고, 막히면 DB 로 나가지 않고
 * Query Guard 갈래의 읽기 실패로 남는다.
 *
 * Rule: YJ-Q029
 */
class DocumentQueryReadQueryGuardTest {

    private static final String BODY = "SELECT doc_key, body FROM thread_msg";
    private static final String OPERATOR = "curator";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(10L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).databaseName("db").build();

    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final QueryGuardGateService gate = mock(QueryGuardGateService.class);
    private DocumentQueryReader reader;

    @BeforeEach
    void setUp() {
        reader = new DocumentQueryReader(null, null, null, null, executor, PhysicalSqlGateways.passthrough(),
                mock(DesignatedOperator.class));
        reader.setQueryGuardGate(gate);
    }

    @Test
    @DisplayName("막힌 판정 — 열거가 고객 DB 로 나가지 않고 Query Guard 갈래로 실패한다")
    void aBlockedJudgementKeepsTheEnumerationOffTheCustomerDb() {
        when(gate.evaluate(anyString(), same(CONNECTION), eq(OPERATOR), any()))
                .thenReturn(QueryGuardGateDecision.blocked("heavy", CONNECTION.getId()));

        DocumentReadFailure failure = catchThrowableOfType(
                () -> reader.enumerate(CONNECTION, BODY, OPERATOR, List.of("doc_key"), false, 10),
                DocumentReadFailure.class);

        assertThat(failure).isNotNull();
        assertThat(failure.kind()).isEqualTo(DocumentReadFailure.Kind.QUERY_GUARD);
        verify(executor, never()).streamBounded(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("지난 판정 — 문서 읽기가 판정받은 DB Source 에서 돌고, 판정 대상은 바깥 SELECT 를 덧씌운 실행문이다")
    void aPassingJudgementLetsTheDocumentReadRunOnTheJudgedSource() throws Exception {
        when(gate.evaluate(anyString(), same(CONNECTION), eq(OPERATOR), any()))
                .thenReturn(QueryGuardGateDecision.skipped("Query Guard disabled for connection"));

        reader.document(CONNECTION, BODY, OPERATOR, List.of("doc_key"), List.<Object>of(7));

        DocumentQuerySql.Wrap wrap = DocumentQuerySql.document(List.of("doc_key"), List.<Object>of(7),
                Dialect.of(CONNECTION.resolveDialect()));
        verify(gate).evaluate(eq(wrap.before() + BODY + wrap.after()), same(CONNECTION), eq(OPERATOR), any());
        verify(executor).streamBounded(any(), same(CONNECTION), any(), any(), eq(OPERATOR), any(), any());
    }
}
