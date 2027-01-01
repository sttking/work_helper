package com.daquv.quvi.service.sql;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.util.List;

import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 직결 DB Source 의 host 칸에 서버를 여럿 적으면 앞에서부터 붙고 붙는 후보에 풀이 묶이며, 하나만 적은 기존 값은
 * 한 글자도 달라지지 않는다. BigQuery 는 http(s) 주소만 endpoint 로 읽는다.
 *
 * Rule: ET-I6, ET-I8
 */
class DbSourceEndpointsTest {

    private static DbSource jdbc(String host, Integer port) {
        return DbSource.builder().dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host(host).port(port).databaseName("db").dbUserId("u").dbUserPw("p").status("ACTIVE").build();
    }

    private static DbSource bigQuery(String host) {
        return DbSource.builder().dbType(DbType.BIGQUERY).connectionType(ConnectionType.JDBC)
                .host(host).databaseName("project").dbUserPw("key.json").status("ACTIVE").build();
    }

    @Test
    void singleHost_isNotRedundant_andTheUrlIsAsBefore() {
        DbSource conn = jdbc("db-1.invalid", 5432);

        assertThat(DbSourceEndpoints.targets(conn)).isEmpty();
        assertThat(DbSourceEndpoints.preferredKey(conn)).isNull();
        assertThat(JdbcDialectConfig.forConnection(conn, 0).getJdbcUrl()).isEqualTo("jdbc:postgresql://db-1.invalid:5432/db");
    }

    @Test
    void severalHosts_shareThePortColumn_unlessTheyCarryTheirOwn() {
        DbSource conn = jdbc("db-1.invalid, db-2.invalid:6543", 5432);

        assertThat(DbSourceEndpoints.targets(conn))
                .extracting(DbSourceEndpoints.Target::host, DbSourceEndpoints.Target::port)
                .containsExactly(tuple("db-1.invalid", 5432),
                        tuple("db-2.invalid", 6543));
    }

    @Test
    void theUrlFollowsTheChosenCandidate() {
        DbSource conn = jdbc("db-1.invalid,db-2.invalid", 5432);
        List<DbSourceEndpoints.Target> targets = DbSourceEndpoints.targets(conn);

        assertThat(JdbcDialectConfig.forConnection(conn, targets.get(1), 0).getJdbcUrl())
                .isEqualTo("jdbc:postgresql://db-2.invalid:5432/db");
        assertThat(JdbcDialectConfig.forConnection(conn, 0).getJdbcUrl()).isEqualTo("jdbc:postgresql://db-1.invalid:5432/db");
    }

    @Test
    void aHostWithoutAPort_makesTheFieldNotRedundant() {
        assertThat(DbSourceEndpoints.targets(jdbc("db-1.invalid,db-2.invalid", null))).isEmpty();
    }

    @Test
    void openFirst_skipsACandidateThatCannotBeOpened_andMarksItDead() {
        DbSource conn = jdbc("down-1.invalid,up-2.invalid", 5432);
        String first = DbSourceEndpoints.targets(conn).get(0).probeKey();

        DbSourceEndpoints.Opened<String> opened = DbSourceEndpoints.openFirst(conn, target -> {
            if (target.host().startsWith("down")) {
                throw new IllegalStateException("pool init failed", new SQLNonTransientConnectionException("refused", "08001"));
            }
            return "pool@" + target.host();
        });

        assertThat(opened.value()).isEqualTo("pool@up-2.invalid");
        assertThat(EndpointHealth.shared().isUp(first)).isFalse();
        assertThat(DbSourceEndpoints.preferred(conn).host()).isEqualTo("up-2.invalid");
    }

    @Test
    void openFirst_failsWithTheLastError_whenNoCandidateOpens() {
        DbSource conn = jdbc("none-1.invalid,none-2.invalid", 5432);

        assertThatThrownBy(() -> DbSourceEndpoints.openFirst(conn, target -> {
            throw new IllegalStateException("refused " + target.host());
        })).hasMessageContaining("none-2.invalid");
    }

    @Test
    void openFirst_onASingleHost_opensOnceWithoutATarget() {
        DbSourceEndpoints.Opened<String> opened = DbSourceEndpoints.openFirst(jdbc("db-1.invalid", 5432),
                target -> target == null ? "legacy" : "redundant");

        assertThat(opened.value()).isEqualTo("legacy");
    }

    @Test
    void thePoolFingerprint_changesWhenThePreferredCandidateChanges() {
        DbSource conn = jdbc("fp-1.invalid,fp-2.invalid", 5432);
        String before = ConnectionPoolCache.fingerprintOf(conn);

        EndpointHealth.shared().reportFailure(DbSourceEndpoints.targets(conn).get(0).probeKey());

        assertThat(ConnectionPoolCache.fingerprintOf(conn)).isNotEqualTo(before);
    }

    @Test
    void proxyAndFileAndSnowflakeConnections_neverReadTheHostAsACandidateList() {
        DbSource proxy = DbSource.builder().dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY)
                .host("gw-1.invalid,gw-2.invalid").port(8080).status("ACTIVE").build();
        DbSource snowflake = DbSource.builder().dbType(DbType.SNOWFLAKE).connectionType(ConnectionType.JDBC)
                .host("acct-1,acct-2").port(443).status("ACTIVE").build();

        assertThat(DbSourceEndpoints.targets(proxy)).isEmpty();
        assertThat(DbSourceEndpoints.targets(snowflake)).isEmpty();
    }

    @Test
    void bigQuery_readsOnlyHttpAddressesAsEndpoints_andOneIsEnough() {
        assertThat(DbSourceEndpoints.targets(bigQuery("https://bq-psc.invalid"))).hasSize(1);
        assertThat(DbSourceEndpoints.targets(bigQuery("https://bq-1.invalid, https://bq-2.invalid:8443")))
                .extracting(DbSourceEndpoints.Target::port).containsExactly(443, 8443);
        // 옛 값은 endpoint 가 아니다
        assertThat(DbSourceEndpoints.targets(bigQuery("bigquery"))).isEmpty();
        assertThat(DbSourceEndpoints.targets(bigQuery("https://bq-1.invalid, legacy"))).isEmpty();
        assertThat(DbSourceEndpoints.targets(bigQuery(null))).isEmpty();
    }

    @Test
    void aBigQueryEndpoint_isProbedAsAnHttpServer_whileAJdbcServerIsProbedByConnectingOnly() {
        assertThat(DbSourceEndpoints.targets(bigQuery("https://bq-1.invalid, http://bq-2.invalid:8080")))
                .extracting(DbSourceEndpoints.Target::probeKey)
                .containsExactly("https://bq-1.invalid:443", "http://bq-2.invalid:8080");
        assertThat(DbSourceEndpoints.targets(jdbc("db-1.invalid,db-2.invalid", 5432)))
                .extracting(DbSourceEndpoints.Target::probeKey)
                .allMatch(key -> key.startsWith(EndpointHealth.TCP_SCHEME));
    }

    @Test
    void openFirst_movesOnAfterAnyFailure_butOnlyAFailureToConnectMarksTheServerDead() {
        DbSource conn = jdbc("auth-1.invalid,auth-2.invalid", 5432);
        String first = DbSourceEndpoints.targets(conn).get(0).probeKey();

        DbSourceEndpoints.Opened<String> opened = DbSourceEndpoints.openFirst(conn, target -> {
            if (target.host().startsWith("auth-1")) {
                throw new IllegalStateException("password authentication failed", new SQLException("bad password", "28P01"));
            }
            return "pool@" + target.host();
        });

        assertThat(opened.value()).isEqualTo("pool@auth-2.invalid");
        assertThat(EndpointHealth.shared().isUp(first)).isTrue();
    }

    @Test
    void aPoolWaitTimeout_leavesABusyServerAlive() throws IOException {
        // 연결을 받는 서버라 주기 점검도 살아 있다고 본다 — 판단을 바꾸는 것은 관찰뿐이다
        try (ServerSocket busy = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            DbSource conn = jdbc(busy.getInetAddress().getHostAddress() + ":" + busy.getLocalPort() + ",standby.invalid", 5432);
            DbSourceEndpoints.Target first = DbSourceEndpoints.ordered(conn).get(0);

            DbSourceEndpoints.observeFailure(first, new SQLTransientConnectionException(
                    "pool - Connection is not available, request timed out after 30000ms."));

            assertThat(EndpointHealth.shared().isUp(first.probeKey())).isTrue();
            assertThat(DbSourceEndpoints.preferred(conn).port()).isEqualTo(busy.getLocalPort());
        }
    }

    @Test
    void aPoolTimeoutCarryingAConnectFailure_marksTheServerDead() {
        DbSource conn = jdbc("refused-1.invalid,refused-2.invalid", 5432);
        DbSourceEndpoints.Target first = DbSourceEndpoints.ordered(conn).get(0);

        DbSourceEndpoints.observeFailure(first, new SQLTransientConnectionException(
                "pool - Connection is not available, request timed out after 30000ms.", "08001",
                new SQLException("Connection refused", "08001")));

        assertThat(EndpointHealth.shared().isUp(first.probeKey())).isFalse();
    }
}
