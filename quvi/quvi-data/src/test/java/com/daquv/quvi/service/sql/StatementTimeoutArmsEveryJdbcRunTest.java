package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.federation.FederationSliceSink;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — JDBC 로 도는 모든 실행(전량 읽기 · 한 페이지 읽기 · federation 추출)은 실행 시간 상한을
 * executeQuery 앞에서 걸고 실행이 어떻게 끝나든 풀어서, 상한을 넘겨 매달린 statement 는 취소되고 끝난 statement 의
 * 감시 작업은 남지 않는다. 상한이 0 이하면 아무 겹도 걸지 않는다.
 */
class StatementTimeoutArmsEveryJdbcRunTest {

    private static final DbSource CONNECTION = DbSource.builder()
            .id(1L)
            .dbType(DbType.DUCKDB)
            .databaseName("timeout.duckdb")
            .build();

    @FunctionalInterface
    interface JdbcRun {
        void run(SqlExecutor executor) throws Exception;
    }

    static Stream<Named<JdbcRun>> jdbcRuns() {
        ExecutableSql sql = new ExecutableSql("SELECT 1");
        return Stream.of(
                Named.of("전량 읽기", executor -> executor.execute(sql, CONNECTION, "wf", "user", Exemption.because("test"))),
                Named.of("한 페이지 읽기", executor -> executor.streamBounded(sql, CONNECTION,
                        new SqlExecutor.BoundedRead(10), "wf", "user", new Discarding(), Exemption.because("test"))),
                Named.of("federation 추출", executor -> executor.executeForFederationStreaming(sql, CONNECTION,
                        "wf", "user", 1000, new DiscardingSlice(), Exemption.because("test"))));
    }

    @ParameterizedTest
    @MethodSource("jdbcRuns")
    void hungStatementIsCancelledOnceTheLimitPasses(JdbcRun run) throws Exception {
        PreparedStatement stmt = mock(PreparedStatement.class);
        CountDownLatch cancelled = new CountDownLatch(1);
        doAnswer(inv -> {
            cancelled.countDown();
            return null;
        }).when(stmt).cancel();
        when(stmt.executeQuery()).thenAnswer(inv -> {
            // 드라이버 캡을 지키지 않는 드라이버처럼 cancel 이 올 때까지 매달린다.
            if (!cancelled.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("상한이 지났는데 statement 가 취소되지 않았다");
            }
            throw new SQLException("statement cancelled");
        });
        SqlExecutor executor = executor(stmt, 1);

        try {
            assertThatThrownBy(() -> run.run(executor)).isInstanceOf(StatementRefusedException.class);
            verify(stmt).setQueryTimeout(1);
            assertThat(executor.pendingStatementWatches()).isZero();
        } finally {
            executor.shutdownWatchdog();
        }
    }

    @ParameterizedTest
    @MethodSource("jdbcRuns")
    void finishedStatementLeavesNoWatch(JdbcRun run) throws Exception {
        PreparedStatement stmt = mock(PreparedStatement.class);
        AtomicInteger watchesDuringQuery = new AtomicInteger(-1);
        SqlExecutor executor = executor(stmt, 600);
        when(stmt.executeQuery()).thenAnswer(inv -> {
            watchesDuringQuery.set(executor.pendingStatementWatches());
            return emptyResultSet();
        });

        try {
            run.run(executor);

            assertThat(watchesDuringQuery).as("상한은 executeQuery 앞에서 걸려야 소비 루프까지 덮는다").hasValue(1);
            assertThat(executor.pendingStatementWatches()).isZero();
        } finally {
            executor.shutdownWatchdog();
        }
    }

    @ParameterizedTest
    @MethodSource("jdbcRuns")
    void failedStatementLeavesNoWatch(JdbcRun run) throws Exception {
        PreparedStatement stmt = mock(PreparedStatement.class);
        AtomicInteger watchesDuringQuery = new AtomicInteger(-1);
        SqlExecutor executor = executor(stmt, 600);
        when(stmt.executeQuery()).thenAnswer(inv -> {
            watchesDuringQuery.set(executor.pendingStatementWatches());
            throw new SQLException("no such table");
        });

        try {
            assertThatThrownBy(() -> run.run(executor)).isInstanceOf(StatementRefusedException.class);

            assertThat(watchesDuringQuery).hasValue(1);
            // 남으면 상한 시각에 이미 close 된 statement 로 cancel 이 날아간다.
            assertThat(executor.pendingStatementWatches()).isZero();
        } finally {
            executor.shutdownWatchdog();
        }
    }

    @ParameterizedTest
    @MethodSource("jdbcRuns")
    void limitOffArmsNothing(JdbcRun run) throws Exception {
        PreparedStatement stmt = mock(PreparedStatement.class);
        AtomicInteger watchesDuringQuery = new AtomicInteger(-1);
        SqlExecutor executor = executor(stmt, 0);
        when(stmt.executeQuery()).thenAnswer(inv -> {
            watchesDuringQuery.set(executor.pendingStatementWatches());
            return emptyResultSet();
        });

        try {
            run.run(executor);

            assertThat(watchesDuringQuery).hasValue(0);
            verify(stmt, never()).setQueryTimeout(anyInt());
        } finally {
            executor.shutdownWatchdog();
        }
    }

    private static SqlExecutor executor(PreparedStatement stmt, int queryTimeoutSeconds) throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.prepareStatement(anyString(), anyInt(), anyInt())).thenReturn(stmt);
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any())).thenReturn(new JdbcTemplate(dataSource));
        return new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class), mock(ProxyService.class),
                JdbcSubjectSessions.off(), queryTimeoutSeconds, 0);
    }

    private static ResultSet emptyResultSet() throws SQLException {
        ResultSetMetaData md = mock(ResultSetMetaData.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.getMetaData()).thenReturn(md);
        return rs;
    }

    private static final class DiscardingSlice implements FederationSliceSink {
        @Override
        public void open(List<ColumnHeader> columns) {
        }

        @Override
        public void accept(List<Object[]> batch) {
        }

        @Override
        public void close() {
        }
    }

    private static final class Discarding implements SqlExecutor.RowBatchHandler {
        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
        }
    }
}
