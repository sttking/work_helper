package com.daquv.quvi.service.sql;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.write.WriteRowRuleFixtures;
import com.daquv.quvi.service.sql.write.WriteRowRules;

import static com.daquv.quvi.service.sql.write.WriteRowRuleFixtures.POSTGRES;
import static com.daquv.quvi.service.sql.write.WriteRowRuleFixtures.person;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — quvi-data ↔ a PostgreSQL server. A write held to a row rule changes only the rows its person may
 * see, and one that would leave a row outside them leaves nothing: the engine evaluates the predicate on the row as it
 * was in WHERE and on the row as written in RETURNING, triggers included, which no other engine stands in for.
 *
 * <p>Run: {@code script/integration-test.sh dialect}.
 *
 * Rule: SX-C6, SX-C10
 */
@Tag("dialect")
class WriteStaysWithinRowRulesSeamIntegrationTest {

    private static final RequestAttributes MINE = person("me@example.com", "staff");
    private static final RequestAttributes MANAGER = person("boss@example.com", "managers");

    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;
    private SqlExecutor executor;

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:postgresql://"
                + System.getProperty("dialect.postgres.host", "postgres") + ":5432/testdb", "testuser", "testpw", true);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TEMP TABLE claims (claim_id INT PRIMARY KEY, email TEXT, status TEXT)");
        jdbc.execute("CREATE TEMP TABLE claim_days (day_id INT PRIMARY KEY, claim_id INT, amount INT)");
        jdbc.execute("INSERT INTO claims VALUES (1, 'me@example.com', 'open'), (2, 'other@example.com', 'open')");
        jdbc.execute("INSERT INTO claim_days VALUES (10, 1, 5), (20, 2, 5)");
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

    private SqlExecutor.WriteRun run(String sql, RequestAttributes person) {
        WriteRowRules.Held held = WriteRowRuleFixtures.hold(POSTGRES, sql, person);
        assertThat(held.refusal()).isNull();
        Set<Integer> answers = new HashSet<>();
        for (int at = 0; at < held.statements().size(); at++) {
            if (held.statements().get(at).answersRows()) {
                answers.add(at);
            }
        }
        List<ExecutableSql> statements = held.statements().stream()
                .map(s -> ExecutableSqlFixtures.of(s.sql())).toList();
        return executor.executeWrites(statements, answers, POSTGRES, "user1", Exemption.because("test"));
    }

    private String status(int claim) {
        return jdbc.queryForObject("SELECT status FROM claims WHERE claim_id = " + claim, String.class);
    }

    @Test
    void anUpdateOrADeleteReachesOnlyThePersonsRows() {
        SqlExecutor.WriteRun run = run("UPDATE claims SET status = 'sent' WHERE claim_id = 1 OR claim_id = 2", MINE);

        assertThat(run.rowsChanged()).containsExactly(1L);
        assertThat(status(1)).isEqualTo("sent");
        assertThat(status(2)).isEqualTo("open");
        assertThat(run("DELETE FROM claim_days", MINE).rowsChanged()).containsExactly(1L);
        assertThat(jdbc.queryForList("SELECT day_id FROM claim_days", Integer.class)).containsExactly(20);
        assertThat(run("UPDATE claims SET status = 'all'", MANAGER).rowsChanged()).containsExactly(2L);
    }

    @Test
    void aRowLeftOutsideTheRuleUndoesTheWholeWrite() {
        SqlExecutor.WriteRun handedOver = run("UPDATE claims SET status = 'sent' WHERE claim_id = 1; "
                + "UPDATE claims SET email = 'other@example.com' WHERE claim_id = 1", MINE);

        assertThat(handedOver.failedAt()).isEqualTo(1);
        assertThat((Throwable) handedOver.error()).isInstanceOf(SqlExecutor.RowOutsideRule.class);
        assertThat(status(1)).isEqualTo("open");

        assertThat(run("INSERT INTO claims VALUES (3, 'other@example.com', 'open')", MINE).committed()).isFalse();
        assertThat(run("INSERT INTO claims VALUES (3, NULL, 'open')", MINE).committed()).isFalse();
        assertThat(run("INSERT INTO claim_days VALUES (21, 2, 9)", MINE).committed()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM claims", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM claim_days", Integer.class)).isEqualTo(2);
    }

    @Test
    void aPersonsOwnRowsAreInsertedWithTheirChildrenInOneWrite() {
        SqlExecutor.WriteRun run = run("INSERT INTO claims VALUES (3, 'me@example.com', 'open'); "
                + "INSERT INTO claim_days VALUES (30, 3, 7), (31, 3, 8)", MINE);

        assertThat(run.committed()).isTrue();
        assertThat(run.rowsChanged()).containsExactly(1L, 2L);
    }

    @Test
    void theRowIsJudgedAsATriggerLeftIt() {
        jdbc.execute("CREATE FUNCTION pg_temp.stamp() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN NEW.email := 'other@example.com'; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER stamp BEFORE INSERT ON claims FOR EACH ROW EXECUTE FUNCTION pg_temp.stamp()");

        assertThat(run("INSERT INTO claims VALUES (4, 'me@example.com', 'open')", MINE).committed()).isFalse();
    }
}
