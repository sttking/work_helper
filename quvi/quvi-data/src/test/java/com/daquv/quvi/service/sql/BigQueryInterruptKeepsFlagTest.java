package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.JobId;
import com.google.cloud.bigquery.QueryJobConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 인터럽트로 끊긴 BigQuery 실행은 스레드의 인터럽트 플래그를 남긴다. 실행은 문장 거절이 아닌 예외로,
 * Query Guard 측정은 timeout 도 측정값도 아닌 오류로 돌아온다 — 취소·종료가 문장 거절이나 측정 결과로 바뀌어 사라지지 않는다.
 */
class BigQueryInterruptKeepsFlagTest {

    private final BigQueryService service = new BigQueryService();
    private final DbSource conn = DbSource.builder().id(1L).dbType(DbType.BIGQUERY)
            .connectionType(ConnectionType.JDBC).databaseName("project").dbUserPw("adc").status("ACTIVE").build();
    private BigQuery client;

    @BeforeEach
    void interruptedQuery() throws Exception {
        client = mock(BigQuery.class);
        when(client.query(any(QueryJobConfiguration.class), any(JobId.class)))
                .thenThrow(new InterruptedException("sleep interrupted"));
        @SuppressWarnings("unchecked")
        ConnectionPoolCache<BigQueryService.BoundClient> clients =
                (ConnectionPoolCache<BigQueryService.BoundClient>) ReflectionTestUtils.getField(service, "clients");
        clients.get(conn, c -> new BigQueryService.BoundClient(client, null));
    }

    @AfterEach
    void clearFlag() {
        Thread.interrupted();
    }

    @Test
    void anInterruptedExecution_keepsTheFlag_andIsNotAStatementRefusal() {
        Throwable thrown = catchThrowable(() -> service.executeQuery(conn, "SELECT 1"));

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        assertThat(thrown).isInstanceOf(BusinessException.class).isNotInstanceOf(StatementRefusedException.class)
                .hasCauseInstanceOf(InterruptedException.class);
        assertThat(((BusinessException) thrown).getExceptionMessage()).isEqualTo(ExceptionMessage.SQL_EXECUTION_FAILED);
    }

    @Test
    void anInterruptedMeasurement_keepsTheFlag_andIsNeitherTimeoutNorMeasured() {
        // 캡 0 — 걸린 시간만으로는 timeout 이 되는 자리에서도 중단은 중단이다.
        BigQueryService.Measured measured = service.measure(conn, new ExecutableSql("SELECT 1"), 0, 1_000, null);

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        assertThat(measured.timedOut()).isFalse();
        assertThat(measured.error()).isNotNull();
    }
}
