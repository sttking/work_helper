package com.daquv.quvi.service.queryguard.execute;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 이중화 직결 DB Source 의 Query Guard execute 풀은 조회 풀처럼 접속을 받고 검증 질의에도 답하는 첫 서버에
 * 묶인다. 접속은 받지만 질의를 거절하는 앞 서버는 건너뛴다.
 *
 * <p>후보는 진짜 local socket 으로 열어 둔다 — 공유 생존 판단의 주기 점검이 후보 순서를 바꾸지 않게. 서버의 질의 응답은 풀 생성을
 * 가로채 흉내 낸다.
 *
 * Rule: ET-I8
 */
class QueryGuardExecutePoolBindingTest {

    private final QueryGuardExecuteDataSourceFactory factory = new QueryGuardExecuteDataSourceFactory();
    private final List<ServerSocket> sockets = new ArrayList<>();

    @AfterEach
    void tearDown() throws IOException {
        factory.close();
        for (ServerSocket socket : sockets) {
            socket.close();
        }
    }

    private int listen() throws IOException {
        ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        sockets.add(socket);
        return socket.getLocalPort();
    }

    private static Connection rejectingQueries() throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.createStatement()).thenThrow(new SQLException("permission denied", "42501"));
        return connection;
    }

    private static Connection answeringQueries() throws SQLException {
        ResultSetMetaData metaData = mock(ResultSetMetaData.class);
        when(metaData.getColumnCount()).thenReturn(1);
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getMetaData()).thenReturn(metaData);
        when(resultSet.getInt(1)).thenReturn(1);
        Statement statement = mock(Statement.class);
        when(statement.executeQuery(anyString())).thenReturn(resultSet);
        Connection connection = mock(Connection.class);
        when(connection.createStatement()).thenReturn(statement);
        return connection;
    }

    @Test
    void aListedServerThatAcceptsConnectionsButRejectsQueries_isSkippedForTheNext() throws Exception {
        int primary = listen();
        int standby = listen();
        String host = InetAddress.getLoopbackAddress().getHostAddress();
        DbSource conn = ConnectionFixtures.createConnection(9201L, DbType.POSTGRESQL);
        conn.setHost(host + ":" + primary + "," + host + ":" + standby);
        ReflectionTestUtils.setField(factory, "maxPoolSize", 2);
        ReflectionTestUtils.setField(factory, "connectionTimeoutMs", 1000L);
        ReflectionTestUtils.setField(factory, "idleTimeoutMs", 10000L);
        ReflectionTestUtils.setField(factory, "maxLifetimeMs", 60000L);

        Connection onPrimary = rejectingQueries();
        Connection onStandby = answeringQueries();
        try (MockedConstruction<HikariDataSource> pools = mockConstruction(HikariDataSource.class, (pool, context) -> {
            String url = ((HikariConfig) context.arguments().get(0)).getJdbcUrl();
            when(pool.getConnection()).thenReturn(url.contains(":" + primary + "/") ? onPrimary : onStandby);
        })) {
            DataSource execute = factory.getOrCreate(conn);

            assertThat(execute.getConnection()).isSameAs(onStandby);
        }
    }
}
