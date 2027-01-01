package com.daquv.quvi.service.sql;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLInvalidAuthorizationSpecException;

import javax.sql.DataSource;

import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 이중화 직결 DB Source 에 묶인 풀에서 접속을 얻지 못해 서버에 닿지 못했으면 그 서버를 죽은 것으로, 접속을 얻었으면
 * 산 것으로 판단하고, 서버가 답하고 거절한 실패(인증 등)는 판단을 바꾸지 않는다.
 *
 * <p>후보는 진짜 local socket 으로 열어 둔다 — 공유 {@link EndpointHealth} 의 주기 점검이 같은 후보를 보고 판단을 되돌리지 않게.
 *
 * Rule: ET-I7
 */
class DbSourceBindingObservationTest {

    private static DbSourceEndpoints.Target listedFirst(ServerSocket server) {
        String host = server.getInetAddress().getHostAddress();
        DbSource conn = DbSource.builder().dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host(host + ":" + server.getLocalPort() + ",standby.invalid").port(5432).databaseName("db")
                .dbUserId("u").dbUserPw("p").status("ACTIVE").build();
        return DbSourceEndpoints.ordered(conn).get(0);
    }

    @Test
    void aConnectionThatCouldNotReachTheServer_marksItDead_andOneThatSucceeded_marksItAlive() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            DbSourceEndpoints.Target target = listedFirst(server);
            DataSource pool = mock(DataSource.class);
            DataSource observed = DbSourceEndpoints.observed(pool, target);

            when(pool.getConnection()).thenThrow(new SQLException("Connection refused", "08001"));
            assertThatThrownBy(observed::getConnection).isInstanceOf(SQLException.class);
            assertThat(EndpointHealth.shared().isUp(target.probeKey())).isFalse();

            Connection connection = mock(Connection.class);
            doReturn(connection).when(pool).getConnection();
            assertThat(observed.getConnection()).isSameAs(connection);
            assertThat(EndpointHealth.shared().isUp(target.probeKey())).isTrue();
        }
    }

    @Test
    void aConnectionTheServerAnsweredAndRefused_leavesItAlive() throws IOException, SQLException {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            DbSourceEndpoints.Target target = listedFirst(server);
            DataSource pool = mock(DataSource.class);
            when(pool.getConnection()).thenThrow(new SQLInvalidAuthorizationSpecException("password authentication failed", "28P01"));

            assertThatThrownBy(DbSourceEndpoints.observed(pool, target)::getConnection).isInstanceOf(SQLException.class);
            assertThat(EndpointHealth.shared().isUp(target.probeKey())).isTrue();
        }
    }

    @Test
    void aPoolNotBoundToAListedServer_isUsedAsItIs() {
        DataSource pool = mock(DataSource.class);

        assertThat(DbSourceEndpoints.observed(pool, null)).isSameAs(pool);
    }
}
