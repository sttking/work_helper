package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetAddress;
import java.net.ServerSocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Purpose: invariant — DB 가 한도 안에 답하지 않으면 연결 테스트는 연결 풀의 문구가 아니라 한도 안에 답이 없었다고 말한다.
 */
class JdbcConnectionTestNoAnswerReasonTest {

    @Test
    void aSilentDatabaseIsSaidNotToHaveAnswered() throws Exception {
        // 받지 않은 연결도 backlog 에서 맺어진다 — 붙기는 하고 답은 없는 DB 다.
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            JdbcTemplateResolver resolver = new JdbcTemplateResolver();
            ReflectionTestUtils.setField(resolver, "testConnectionTimeout", 1000L);
            DbSource source = DbSource.builder()
                    .dbType(DbType.MYSQL).connectionType(ConnectionType.JDBC)
                    .host("127.0.0.1").port(silent.getLocalPort()).databaseName("db").dbUserId("u").dbUserPw("p")
                    .build();

            Throwable failure = catchThrowable(() -> resolver.testConnection(source));

            assertThat(ConnectivityTestResult.rootMessage(failure))
                    .isEqualTo("연결 테스트 한도(1000ms) 안에 DB 가 답하지 않았습니다.");
        }
    }
}
