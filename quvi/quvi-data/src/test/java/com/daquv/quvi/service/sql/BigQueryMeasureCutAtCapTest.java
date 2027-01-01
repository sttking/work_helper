package com.daquv.quvi.service.sql;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.List;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryError;
import com.google.cloud.bigquery.BigQueryException;
import com.google.cloud.bigquery.JobId;
import com.google.cloud.bigquery.QueryJobConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 캡이 지난 뒤 실패한 BigQuery 측정은 job 이 상한에 끊겼거나 결과를 기다리던 읽기가 시간 초과로 끊겼을 때만
 * timeout 으로 남는다. 연결·인증 실패와 job 거부는 걸린 시간과 상관없이 측정값이 아니다 — 빠르기를 말하지 않는 실패가 느림 근거가
 * 되지 않는다.
 *
 * <p>캡 0 으로 잰다 — 걸린 시간만으로는 모두 timeout 이 되는 자리다.
 *
 * Rule: YJ-Q041
 */
class BigQueryMeasureCutAtCapTest {

    private final BigQueryService service = new BigQueryService();
    private final DbSource conn = DbSource.builder().id(1L).dbType(DbType.BIGQUERY)
            .connectionType(ConnectionType.JDBC).databaseName("project").dbUserPw("adc").status("ACTIVE").build();
    private BigQuery client;

    @BeforeEach
    void cachedClient() {
        client = mock(BigQuery.class);
        @SuppressWarnings("unchecked")
        ConnectionPoolCache<BigQueryService.BoundClient> clients =
                (ConnectionPoolCache<BigQueryService.BoundClient>) ReflectionTestUtils.getField(service, "clients");
        clients.get(conn, c -> new BigQueryService.BoundClient(client, null));
    }

    private BigQueryService.Measured measureFailingWith(Exception failure) throws Exception {
        when(client.query(any(QueryJobConfiguration.class), any(JobId.class))).thenThrow(failure);
        return service.measure(conn, new ExecutableSql("SELECT 1"), 0, 1_000, null);
    }

    @Test
    void aJobStoppedAtItsLimit_isATimeout() throws Exception {
        BigQueryService.Measured measured = measureFailingWith(new BigQueryException(List.of(
                new BigQueryError("stopped", null, "Job execution was cancelled: Job timed out after 1 sec"))));

        assertThat(measured.timedOut()).isTrue();
        assertThat(measured.error()).isNull();
    }

    @Test
    void aReadThatTimedOutWaitingForTheJob_isATimeout() throws Exception {
        BigQueryService.Measured measured = measureFailingWith(
                new BigQueryException(new SocketTimeoutException("Read timed out")));

        assertThat(measured.timedOut()).isTrue();
    }

    @Test
    void anUnreachableEndpoint_isNotATimeout() throws Exception {
        BigQueryService.Measured measured = measureFailingWith(
                new RuntimeException("query failed", new ConnectException("Connection refused")));

        assertThat(measured.timedOut()).isFalse();
        assertThat(measured.error()).isNotNull();
    }

    @Test
    void aConnectTimeout_isNotATimeout() throws Exception {
        BigQueryService.Measured measured = measureFailingWith(
                new BigQueryException(new SocketTimeoutException("Connect timed out")));

        assertThat(measured.timedOut()).isFalse();
        assertThat(measured.error()).isNotNull();
    }

    @Test
    void anAuthenticationFailure_isNotATimeout() throws Exception {
        BigQueryService.Measured measured = measureFailingWith(
                new BigQueryException(401, "Request had invalid authentication credentials"));

        assertThat(measured.timedOut()).isFalse();
        assertThat(measured.error()).isNotNull();
    }

    @Test
    void aRejectedJob_isNotATimeout() throws Exception {
        BigQueryService.Measured measured = measureFailingWith(new BigQueryException(400, "Syntax error",
                new BigQueryError("invalidQuery", null, "Syntax error: Unexpected end of script")));

        assertThat(measured.timedOut()).isFalse();
        assertThat(measured.rejectedByDb()).isTrue();
    }
}
