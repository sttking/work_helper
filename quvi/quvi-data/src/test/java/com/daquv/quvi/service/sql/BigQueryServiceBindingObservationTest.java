package com.daquv.quvi.service.sql;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryException;
import com.google.cloud.bigquery.JobId;
import com.google.cloud.bigquery.QueryJobConfiguration;
import com.google.cloud.bigquery.TableResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 이중화 직결 BigQuery DB Source 의 endpoint 는 HTTP 서버로 판단한다: 서버에 닿지 못했거나 502·503·504 로
 * 답한 호출은 그 client 가 묶인 후보를 죽은 것으로, 성공한 호출은 산 것으로 판단하며, 그 사이 지금 쓸 후보가 다른 후보로 옮겨 가
 * 있어도 다른 후보는 건드리지 않는다.
 *
 * <p>후보는 진짜 local HTTP 서버로 열어 둔다 — 공유 {@link EndpointHealth} 의 주기 점검이 같은 후보를 보고 판단을 되돌리지 않게.
 *
 * Rule: ET-I7
 */
class BigQueryServiceBindingObservationTest {

    private final BigQueryService service = new BigQueryService();

    /** 모든 경로에 {@code status} 로 답하는 서버 — 주기 점검도 이 답으로 판단한다. */
    private static HttpServer answering(int status) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private DbSource listing(HttpServer first, HttpServer second) {
        String host = "http://" + first.getAddress().getAddress().getHostAddress() + ":" + first.getAddress().getPort()
                + ",http://" + second.getAddress().getAddress().getHostAddress() + ":" + second.getAddress().getPort();
        return DbSource.builder().id(1L).dbType(DbType.BIGQUERY).connectionType(ConnectionType.JDBC)
                .host(host).databaseName("project").dbUserPw("adc").status("ACTIVE").build();
    }

    /** 지금 쓸 후보(첫째)와 다른 둘째에 묶인 client 를 캐시에 심는다. */
    private BigQuery bindToSecond(DbSource conn, DbSourceEndpoints.Target second) {
        BigQuery client = mock(BigQuery.class);
        @SuppressWarnings("unchecked")
        ConnectionPoolCache<BigQueryService.BoundClient> clients =
                (ConnectionPoolCache<BigQueryService.BoundClient>) ReflectionTestUtils.getField(service, "clients");
        clients.get(conn, c -> new BigQueryService.BoundClient(client, second));
        return client;
    }

    @Test
    void aCallThatCouldNotReachItsServer_marksTheServerItWasBoundTo_notTheOneNowPreferred() throws Exception {
        HttpServer first = answering(404);
        HttpServer second = answering(404);
        try {
            DbSource conn = listing(first, second);
            List<DbSourceEndpoints.Target> listed = DbSourceEndpoints.targets(conn);
            DbSourceEndpoints.Target preferred = DbSourceEndpoints.preferred(conn);
            DbSourceEndpoints.Target bound = listed.get(1);
            assertThat(preferred.probeKey()).isNotEqualTo(bound.probeKey());
            BigQuery client = bindToSecond(conn, bound);
            when(client.query(any(QueryJobConfiguration.class), any(JobId.class)))
                    .thenThrow(new RuntimeException("query failed", new ConnectException("Connection refused")));

            BigQueryService.Measured measured = service.measure(conn, new ExecutableSql("SELECT 1"), 60_000, 1_000, null);

            assertThat(measured.error()).isNotNull();
            assertThat(EndpointHealth.shared().isUp(bound.probeKey())).isFalse();
            assertThat(EndpointHealth.shared().isUp(preferred.probeKey())).isTrue();
        } finally {
            first.stop(0);
            second.stop(0);
        }
    }

    @Test
    void aCallAnsweredServiceUnavailable_marksTheServerItWasBoundTo_dead() throws Exception {
        HttpServer first = answering(404);
        HttpServer second = answering(503);
        try {
            DbSource conn = listing(first, second);
            DbSourceEndpoints.Target preferred = DbSourceEndpoints.preferred(conn);
            DbSourceEndpoints.Target bound = DbSourceEndpoints.targets(conn).get(1);
            BigQuery client = bindToSecond(conn, bound);
            when(client.query(any(QueryJobConfiguration.class), any(JobId.class)))
                    .thenThrow(new BigQueryException(503, "Service Unavailable"));

            BigQueryService.Measured measured = service.measure(conn, new ExecutableSql("SELECT 1"), 60_000, 1_000, null);

            assertThat(measured.error()).isNotNull();
            assertThat(EndpointHealth.shared().isUp(bound.probeKey())).isFalse();
            assertThat(EndpointHealth.shared().isUp(preferred.probeKey())).isTrue();
        } finally {
            first.stop(0);
            second.stop(0);
        }
    }

    @Test
    void aCallRefusedWithAnotherStatus_leavesTheServerAlive() throws Exception {
        HttpServer first = answering(404);
        HttpServer second = answering(404);
        try {
            DbSource conn = listing(first, second);
            DbSourceEndpoints.Target bound = DbSourceEndpoints.targets(conn).get(1);
            DbSourceEndpoints.preferred(conn);
            BigQuery client = bindToSecond(conn, bound);
            when(client.query(any(QueryJobConfiguration.class), any(JobId.class)))
                    .thenThrow(new BigQueryException(400, "Syntax error"));

            BigQueryService.Measured measured = service.measure(conn, new ExecutableSql("SELECT 1"), 60_000, 1_000, null);

            assertThat(measured.error()).isNotNull();
            assertThat(EndpointHealth.shared().isUp(bound.probeKey())).isTrue();
        } finally {
            first.stop(0);
            second.stop(0);
        }
    }

    @Test
    void aCallThatSucceeded_marksTheServerItWasBoundTo_alive() throws Exception {
        HttpServer first = answering(404);
        HttpServer second = answering(404);
        try {
            DbSource conn = listing(first, second);
            DbSourceEndpoints.Target bound = DbSourceEndpoints.targets(conn).get(1);
            DbSourceEndpoints.preferred(conn);
            EndpointHealth.shared().reportFailure(bound.probeKey());
            BigQuery client = bindToSecond(conn, bound);
            TableResult result = mock(TableResult.class);
            when(result.iterateAll()).thenReturn(List.of());
            when(client.query(any(QueryJobConfiguration.class), any(JobId.class))).thenReturn(result);

            BigQueryService.Measured measured = service.measure(conn, new ExecutableSql("SELECT 1"), 60_000, 1_000, null);

            assertThat(measured.error()).isNull();
            assertThat(EndpointHealth.shared().isUp(bound.probeKey())).isTrue();
        } finally {
            first.stop(0);
            second.stop(0);
        }
    }
}
