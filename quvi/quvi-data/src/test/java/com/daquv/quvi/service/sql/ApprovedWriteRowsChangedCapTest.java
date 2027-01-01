package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.write.WriteErrorKind;

/**
 * Purpose: boundary — over JDBC, an approved write whose statements change more rows in total than the DB Source's result
 * row cap is rolled back whole, statements before the one that crossed it included, with a reason naming the cap; at
 * the cap it commits, and a DB Source without a cap bounds nothing.
 *
 * Rule: SX-C10
 */
class ApprovedWriteRowsChangedCapTest {

    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;
    private SqlExecutor executor;

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:h2:mem:rows-changed-cap-" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "", true);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE orders (id INT PRIMARY KEY, status VARCHAR(10))");
        jdbc.execute("INSERT INTO orders VALUES (1, 'open'), (2, 'open'), (3, 'open')");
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
    void rowsChangedPastTheCapRollBackEveryStatement() throws Exception {
        SqlExecutor.WriteRun run = executor.executeWrites(List.of(
                ExecutableSqlFixtures.of("UPDATE orders SET status = 'held' WHERE id = 1"),
                ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed' WHERE id > 1")), source(2L), "user1",
                Exemption.because("test"));

        assertThat(run.committed()).isFalse();
        assertThat(run.failedAt()).isEqualTo(1);
        assertThat((Throwable) run.error()).isInstanceOf(SqlExecutor.RowsChangedOverCap.class);
        assertThat(run.error().getMessage()).contains("result row cap of 2");
        assertThat(WriteErrorKind.of(run.error(), DbType.POSTGRESQL)).isEqualTo(WriteErrorKind.ROW_CAP);
        assertThat(jdbc.queryForList("SELECT status FROM orders", String.class)).containsOnly("open");
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getAutoCommit()).isTrue();
        }
    }

    @Test
    void rowsChangedUpToTheCapCommit() {
        SqlExecutor.WriteRun run = executor.executeWrites(List.of(
                ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed' WHERE id < 3")), source(2L), "user1",
                Exemption.because("test"));

        assertThat(run.committed()).isTrue();
        assertThat(run.rowsChanged()).containsExactly(2L);
    }

    @Test
    void aDbSourceWithoutACapBoundsNothing() {
        SqlExecutor.WriteRun run = executor.executeWrites(List.of(
                ExecutableSqlFixtures.of("UPDATE orders SET status = 'closed'")), source(null), "user1",
                Exemption.because("test"));

        assertThat(run.committed()).isTrue();
        assertThat(run.rowsChanged()).containsExactly(3L);
    }

    private static DbSource source(Long cap) {
        DbSource source = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).build();
        source.applyResultRowCap(cap);
        return source;
    }
}
