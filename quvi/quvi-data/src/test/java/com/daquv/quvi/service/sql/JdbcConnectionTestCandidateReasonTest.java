package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-12-30 이중화 후보 하나가 붙지 못했을 때 연결 테스트 안내가 거절된 까닭 대신
 * "Failed to obtain JDBC Connection" 만 보였다. 안내는 그 후보가 붙지 못한 가장 깊은 원인을 싣는다.
 */
class JdbcConnectionTestCandidateReasonTest {

    @Test
    void unreachedCandidateIsNamedWithItsRootCause() throws Exception {
        // 거절되는 포트를 시험 내내 쥐고 있는다 — 듣지 않는 소켓이 묶은 포트는 붙으면 거절되고 남이 가져가지 못한다. 열었다 닫아
        // 얻은 포트는 함께 도는 다른 시험의 서버가 곧 받아 가서, 거절 대신 그 서버의 답이 원인으로 실렸다.
        try (Socket held = new Socket()) {
            held.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            int refusing = held.getLocalPort();
            // 닿는 후보만 흉내 낸다 — 거절되는 후보는 실제 풀과 드라이버를 거친다.
            JdbcTemplateResolver resolver = new JdbcTemplateResolver() {
                @Override
                List<String> testConnection(DbSource dbConnection, DbSourceEndpoints.Target target) {
                    return target.port() == refusing ? super.testConnection(dbConnection, target) : List.of();
                }
            };
            ReflectionTestUtils.setField(resolver, "testConnectionTimeout", 3000L);
            DbSource conn = DbSource.builder()
                    .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                    .host("127.0.0.1:" + refusing + ",127.0.0.1:1").port(5432).databaseName("db")
                    .dbUserId("u").dbUserPw("p")
                    .build();

            assertThat(resolver.testConnection(conn)).singleElement().asString()
                    .contains("127.0.0.1:" + refusing)
                    .containsIgnoringCase("refused");
        }
    }
}
