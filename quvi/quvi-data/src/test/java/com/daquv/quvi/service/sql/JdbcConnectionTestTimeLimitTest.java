package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Purpose: incident — 2026-12-22 닿지 않는 주소로 연결 테스트를 하면 test-connection-timeout-ms(5초)가 아니라 약 11초 뒤에
 * 실패했고, 연결을 받아 놓고 답하지 않는 DB 에는 끝나지 않았다. 연결 테스트는 DB 가 답하지 않아도 한도 안에서 실패로 끝난다.
 */
// 경과시간 상한을 단언한다 — 다른 테스트와 CPU 를 나눠 쓰면 상한이 부하 측정이 된다.
@Isolated
class JdbcConnectionTestTimeLimitTest {

    private static final long LIMIT_MS = 1000L;

    // 스키마를 지정한 MySQL 의 풀은 재연결을 켠다 — 테스트 풀까지 켜 두면 드라이버가 다시 시도하느라 한도를 넘기고 거절된 까닭을 잃는다.
    @Test
    void mysqlWithSchemaKeepsTheLimitAndTheReason() throws Exception {
        List<Socket> held = new CopyOnWriteArrayList<>();
        try (ServerSocket silent = new ServerSocket(0); ServerSocket refusing = new ServerSocket(0)) {
            serve(silent, held::add);
            serve(refusing, JdbcConnectionTestTimeLimitTest::denyMysql);

            long start = System.nanoTime();
            Throwable silence = failureOf(mysqlWithSchema(silent.getLocalPort()));
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

            assertThat(silence).isNotNull();
            assertThat(elapsedMs).isLessThan(LIMIT_MS + 900L);
            assertThat(ConnectivityTestResult.rootMessage(failureOf(mysqlWithSchema(refusing.getLocalPort()))))
                    .contains("Access denied");
        } finally {
            for (Socket socket : held) {
                socket.close();
            }
        }
    }

    private static DbSource mysqlWithSchema(int port) {
        return DbSource.builder()
                .dbType(DbType.MYSQL).connectionType(ConnectionType.JDBC)
                .host("127.0.0.1").port(port).databaseName("db").schemaName("sales")
                .dbUserId("u").dbUserPw("p")
                .build();
    }

    private static Throwable failureOf(DbSource source) {
        JdbcTemplateResolver resolver = new JdbcTemplateResolver();
        ReflectionTestUtils.setField(resolver, "testConnectionTimeout", LIMIT_MS);
        return assertTimeoutPreemptively(Duration.ofSeconds(12),
                () -> catchThrowable(() -> resolver.testConnection(source)));
    }

    private interface Peer {
        void accept(Socket socket) throws IOException;
    }

    private static void serve(ServerSocket server, Peer peer) {
        Thread acceptor = new Thread(() -> {
            try {
                while (true) {
                    peer.accept(server.accept());
                }
            } catch (IOException closed) {
                // 서버 소켓을 닫으면 끝난다.
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
    }

    // 인사 대신 ERR packet 하나로 답한다: 길이 3바이트, 순번, 0xFF, 오류 번호 1045, 문구.
    private static void denyMysql(Socket socket) throws IOException {
        try (socket) {
            byte[] text = "Access denied for user 'u'".getBytes(StandardCharsets.US_ASCII);
            ByteArrayOutputStream packet = new ByteArrayOutputStream();
            packet.write(text.length + 3);
            packet.write(0);
            packet.write(0);
            packet.write(0);
            packet.write(0xFF);
            packet.write(1045 & 0xFF);
            packet.write(1045 >> 8);
            packet.write(text);
            socket.getOutputStream().write(packet.toByteArray());
            socket.getOutputStream().flush();
        }
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "MYSQL", "MSSQL", "ORACLE"})
    void silentDatabaseFailsWithinTheTestLimit(DbType dbType) throws Exception {
        List<Socket> held = new CopyOnWriteArrayList<>();
        try (ServerSocket silent = new ServerSocket(0)) {
            Thread acceptor = new Thread(() -> {
                try {
                    while (true) {
                        held.add(silent.accept());
                    }
                } catch (Exception closed) {
                    // 서버 소켓을 닫으면 끝난다.
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();

            JdbcTemplateResolver resolver = new JdbcTemplateResolver();
            ReflectionTestUtils.setField(resolver, "testConnectionTimeout", LIMIT_MS);
            DbSource conn = DbSource.builder()
                    .dbType(dbType).connectionType(ConnectionType.JDBC)
                    .host("127.0.0.1").port(silent.getLocalPort()).databaseName("db")
                    .dbUserId("u").dbUserPw("p")
                    .build();

            long start = System.nanoTime();
            Throwable failure = assertTimeoutPreemptively(Duration.ofSeconds(12),
                    () -> catchThrowable(() -> resolver.testConnection(conn)));
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

            assertThat(failure).isNotNull();
            assertThat(elapsedMs).isLessThan(LIMIT_MS + 2000L);
        } finally {
            for (Socket socket : held) {
                socket.close();
            }
        }
    }
}
