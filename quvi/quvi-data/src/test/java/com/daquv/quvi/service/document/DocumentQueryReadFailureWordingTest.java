package com.daquv.quvi.service.document;

import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecuteAsRefusedException;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Document Query 읽기의 실패가 원문 그대로 남는 것은 DB 가 그 문장을 거부한 사유와 호출자가 할 일을 적은
 * 거절뿐이다. 연결·pool·결과 처리 같은 그 밖의 실패는 정해진 문구와 오류 ID 만 싣고, 원문은 싣지 않는다.
 *
 * Rule: SS-I9
 */
class DocumentQueryReadFailureWordingTest {

    private static final String BODY = "SELECT doc_key, body FROM thread_msg";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(10L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).databaseName("db").build();

    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final DocumentQueryReader reader = new DocumentQueryReader(null, null, null, null, executor,
            PhysicalSqlGateways.passthrough(), mock(DesignatedOperator.class));

    @AfterEach
    void clearMdc() {
        MDC.remove("requestId");
    }

    @Test
    void theDatabasesRefusalOfTheStatementStaysAsWritten() {
        String raw = "ERROR: relation \"memo\" does not exist";
        DocumentReadFailure failure = failureWhenTheReadThrows(
                new StatementRefusedException("Query Execution Failed: " + raw, new SQLException(raw)));

        assertThat(failure.getMessage()).isEqualTo(raw);
    }

    @Test
    void aRefusalBeforeExecutionStaysAsWritten() {
        String refusal = "이 DB Source 는 실행 주체로 전환하지 못했습니다.";
        DocumentReadFailure failure = failureWhenTheReadThrows(new ExecuteAsRefusedException(refusal));

        assertThat(failure.getMessage()).isEqualTo(refusal);
    }

    @Test
    void aConnectionFailureShowsTheFixedWordingAndTheErrorIdOnly() {
        MDC.put("requestId", "req-1");
        DocumentReadFailure failure = failureWhenTheReadThrows(new CannotGetJdbcConnectionException(
                "Failed to obtain JDBC Connection",
                new SQLException("Connection refused: jdbc:postgresql://10.0.0.5:5432/db")));

        assertThat(failure.getMessage()).contains("오류 ID: req-1").doesNotContain("10.0.0.5")
                .doesNotContain("JDBC");
    }

    @Test
    void aResultHandlingFailureOutsideARequestStillCarriesAnErrorId() {
        DocumentReadFailure failure = failureWhenTheReadThrows(new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                "Streaming result handling failed: /var/lib/quvi/spill/0001.tmp", new IllegalStateException()));

        assertThat(failure.getMessage()).containsPattern("오류 ID: \\S+\\)").doesNotContain("/var/lib")
                .doesNotContain("IllegalStateException");
    }

    private DocumentReadFailure failureWhenTheReadThrows(RuntimeException thrown) {
        when(executor.streamBounded(any(), any(), any(), any(), any(), any(), any())).thenThrow(thrown);
        DocumentReadFailure failure = catchThrowableOfType(
                () -> reader.sample(CONNECTION, BODY, "curator", 5), DocumentReadFailure.class);
        assertThat(failure).isNotNull();
        assertThat(failure.kind()).isEqualTo(DocumentReadFailure.Kind.CUSTOMER_DB);
        return failure;
    }
}
