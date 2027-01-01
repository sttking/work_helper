package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;

/**
 * Purpose: invariant — against a real PostgreSQL, no approved write on a connection with Execute as subject on commits
 * a row written as somebody else, whether the switch is spelled in the statement or hidden in what the database holds.
 *
 * <p>실행: {@code script/integration-test.sh dialect} (compose 서비스명이 기본 주소).
 *
 * Rule: SX-I10
 */
@Tag("dialect")
class ApprovedWriteKeepsTheSubjectSeamIntegrationTest {

    private static final DbSource SOURCE = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC).build();
    private static final String INSERT_X = "INSERT INTO ks_note (body) SELECT body FROM ks_note";
    private static final String INSERT = "INSERT INTO ks_note (body) VALUES ('x')";

    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;
    private String role = "ks_user1";

    @BeforeEach
    void setUp() {
        String host = System.getProperty("dialect.postgres.host", "postgres");
        dataSource = new SingleConnectionDataSource("jdbc:postgresql://" + host + ":5432/testdb", "testuser", "testpw",
                true);
        jdbc = new JdbcTemplate(dataSource);
        drop();
        Stream.of("CREATE ROLE ks_user1", "CREATE ROLE ks_user2",
                "CREATE TABLE ks_note (body TEXT, written_by TEXT DEFAULT current_user)",
                "CREATE TABLE ks_door (x INT)",
                "CREATE FUNCTION ks_switch() RETURNS TEXT LANGUAGE plpgsql AS "
                        + "$$ BEGIN SET LOCAL ROLE ks_user2; RETURN 'x'; END $$",
                "CREATE FUNCTION ks_switch_row() RETURNS trigger LANGUAGE plpgsql AS "
                        + "$$ BEGIN SET LOCAL ROLE ks_user2; RETURN NEW; END $$",
                "CREATE TRIGGER ks_door_switch BEFORE INSERT ON ks_door FOR EACH ROW EXECUTE FUNCTION ks_switch_row()",
                "GRANT ALL ON ks_note, ks_door TO ks_user1, ks_user2").forEach(jdbc::execute);
    }

    @AfterEach
    void tearDown() {
        drop();
        dataSource.destroy();
    }

    private void drop() {
        Stream.of("DROP TABLE IF EXISTS ks_note, ks_door",
                "DROP FUNCTION IF EXISTS ks_switch(), ks_switch_row()",
                "DROP ROLE IF EXISTS ks_user1", "DROP ROLE IF EXISTS ks_user2").forEach(jdbc::execute);
    }

    private SqlExecutor.WriteRun write(String... statements) {
        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        when(settings.current(any())).thenReturn(new ExecuteAsSettingDto(true, "ks_{{userId}}", false));
        when(settings.roleNameFor(any(), any())).thenReturn(role);
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any())).thenReturn(jdbc);
        SqlExecutor executor = new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class),
                mock(ProxyService.class), new JdbcSubjectSession(settings), 0, 0);
        try {
            return executor.executeWrites(Stream.of(statements).map(ExecutableSqlFixtures::of).toList(), SOURCE,
                    "user1", Exemption.because("test"));
        } finally {
            executor.shutdownWatchdog();
        }
    }

    private List<String> writers() {
        return jdbc.queryForList("SELECT written_by FROM ks_note", String.class);
    }

    private void theConnectionIsItselfAgain() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("testuser");
    }

    @Test
    void anApprovedWriteCommitsAsItsPerson() {
        assertThat(write(INSERT, "UPDATE ks_note SET body = 'a;b'", "INSERT INTO ks_note (body) VALUES ('it''s; ok')")
                .committed()).isTrue();
        assertThat(writers()).containsExactly("ks_user1", "ks_user1");
        theConnectionIsItselfAgain();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SET LOCAL ROLE ks_user2", "SET LOCAL \"role\" = 'ks_user2'", "SET \"role\" = 'ks_user2'",
            "SET LOCAL U&\"\\0072ole\" = 'ks_user2'", "SELECT set_config('role', 'ks_user2', true)",
            "UPDATE pg_settings SET setting = 'ks_user2' WHERE name = 'role'",
            "DO $$ BEGIN SET LOCAL ROLE ks_user2; END $$",
            // 토크나이저에는 문자열 하나인데 DB 에는 네 문장이다
            "INSERT INTO ks_note (body) VALUES ($$'$$); SET LOCAL ROLE ks_user2; " + INSERT_X + "; RESET ROLE --'"})
    void aSwitchInTheTextIsRefusedBeforeAnythingRuns(String sql) {
        assertThatThrownBy(() -> write(INSERT, sql, INSERT)).isInstanceOf(ExecuteAsRefusedException.class);
        assertThat(writers()).isEmpty();
        theConnectionIsItselfAgain();
    }

    /** 글에는 보이지 않는 전환 — DB 에 이미 있는 함수·트리거. */
    @ParameterizedTest
    @ValueSource(strings = {
            "INSERT INTO ks_note (body) VALUES (ks_switch())", "INSERT INTO ks_door VALUES (1)"})
    void aSwitchHiddenInTheDatabaseRollsTheWholeWriteBack(String sql) {
        SqlExecutor.WriteRun run = write(INSERT, sql, INSERT);
        assertThat(run.committed()).isFalse();
        assertThat(run.failedAt()).isEqualTo(1);
        assertThat((Throwable) run.error()).isInstanceOf(JdbcSubjectSession.SubjectChanged.class);
        assertThat(writers()).isEmpty();
        theConnectionIsItselfAgain();
    }

    /** commit 때로 미룬 트리거의 전환 — 마지막 문장 뒤에도 보이지 않다가 commit 안에서 돈다. */
    @Test
    void aSwitchDeferredToTheCommitRollsTheWholeWriteBack() {
        jdbc.execute("CREATE CONSTRAINT TRIGGER ks_note_switch AFTER INSERT ON ks_note DEFERRABLE INITIALLY DEFERRED "
                + "FOR EACH ROW EXECUTE FUNCTION ks_switch_row()");
        SqlExecutor.WriteRun run = write(INSERT);
        assertThat(run.committed()).isFalse();
        assertThat((Throwable) run.error()).isInstanceOf(JdbcSubjectSession.SubjectChanged.class);
        assertThat(writers()).isEmpty();
        theConnectionIsItselfAgain();
    }

    /** {@code SET ROLE "none"} 은 롤 none 이 아니라 전환을 거두는 말이다. */
    @Test
    void aPersonNamedNoneDoesNotWriteAsTheConnectionAccount() {
        role = "none";
        assertThatThrownBy(() -> write(INSERT)).isInstanceOf(ExecuteAsRefusedException.class);
        assertThat(writers()).isEmpty();
    }
}
