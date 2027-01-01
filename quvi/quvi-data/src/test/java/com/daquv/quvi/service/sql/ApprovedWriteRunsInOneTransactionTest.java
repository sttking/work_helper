package com.daquv.quvi.service.sql;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the statements of an approved write commit together or not at all: when one fails, the ones
 * before it are rolled back and the failure says which statement the engine refused; every statement reports the rows
 * it changed; the pooled connection goes back with auto-commit as it found it — also when the run breaks with something
 * other than the engine's refusal, since turning auto-commit back on would commit the statements before it.
 *
 * Rule: SX-C6
 */
class ApprovedWriteRunsInOneTransactionTest {

    private static final DbSource SOURCE = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC).build();

    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;
    private SqlExecutor executor;

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:h2:mem:approved-write-" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "", true);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE orders (id INT PRIMARY KEY, status VARCHAR(10))");
        jdbc.execute("INSERT INTO orders VALUES (1, 'open'), (2, 'open')");
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any())).thenReturn(jdbc);
        executor = new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class),
                mock(ProxyService.class), JdbcSubjectSessions.off(), 0, 0);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownWatchdog();
        dataSource.destroy();
    }

    @Test
    void allStatementsCommitTogetherWithTheRowsEachChanged() throws Exception {
        SqlExecutor.WriteRun run = executor.executeWrites(List.of(
                ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed' WHERE id = 1"),
                ExecutableSqlFixtures.of("DELETE FROM orders WHERE status = 'open';")), SOURCE, "user1",
                Exemption.because("test"));

        assertThat(run.committed()).isTrue();
        assertThat(run.rowsChanged()).containsExactly(1L, 1L);
        assertThat(jdbc.queryForList("SELECT id FROM orders", Integer.class)).containsExactly(1);
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getAutoCommit()).isTrue();
        }
    }

    @Test
    void aFailedStatementRollsBackTheOnesBeforeIt() throws Exception {
        SqlExecutor.WriteRun run = executor.executeWrites(List.of(
                ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed'"),
                ExecutableSqlFixtures.of("INSERT INTO no_such_table VALUES (1)")), SOURCE, "user1",
                Exemption.because("test"));

        assertThat(run.committed()).isFalse();
        assertThat(run.failedAt()).isEqualTo(1);
        assertThat((Throwable) run.error()).isNotNull();
        assertThat(jdbc.queryForList("SELECT status FROM orders", String.class)).containsOnly("open");
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getAutoCommit()).isTrue();
        }
    }

    @Test
    void aRunBrokenByANonSqlFailureStillRollsBackTheOnesBeforeIt() throws Exception {
        Connection real = dataSource.getConnection();
        AtomicInteger statements = new AtomicInteger();
        Connection breaksOnSecond = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if ("createStatement".equals(method.getName()) && statements.incrementAndGet() == 2) {
                        throw new IllegalStateException("broke between statements");
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any()))
                .thenReturn(new JdbcTemplate(new SingleConnectionDataSource(breaksOnSecond, true)));
        SqlExecutor breaking = new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class),
                mock(ProxyService.class), JdbcSubjectSessions.off(), 0, 0);
        try {
            assertThatThrownBy(() -> breaking.executeWrites(List.of(
                    ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed'"),
                    ExecutableSqlFixtures.of("DELETE FROM orders")), SOURCE, "user1", Exemption.because("test")))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            breaking.shutdownWatchdog();
        }

        assertThat(jdbc.queryForList("SELECT status FROM orders", String.class)).containsExactly("open", "open");
        assertThat(real.getAutoCommit()).isTrue();
    }
}
