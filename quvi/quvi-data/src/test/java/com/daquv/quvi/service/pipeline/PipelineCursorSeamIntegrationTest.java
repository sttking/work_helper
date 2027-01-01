package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * boundary — Pipeline cursor ↔ real PostgreSQL (compose service {@code postgres}). PostgreSQL refuses to compare a
 * bigint, date or timestamp column with a varchar parameter, so {@code ${cursor}} bound as text failed every incremental
 * DB source there; bound with the cursor column's type it returns exactly the rows past the cursor. A timestamp column's
 * largest value read back from the target compares with a cursor that kept its seconds.
 * Values are bound with {@code setObject}, as {@code SqlExecutor} binds a DB source statement's parameters.
 *
 * <p>Run: {@code script/integration-test.sh dialect}. Host: {@code DIALECT_POSTGRES_HOST} (default the compose service
 * name).
 */
@Tag("dialect")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PipelineCursorSeamIntegrationTest {

    private static final Column SEQ = Column.of("seq", NeutralType.BIGINT, null, null, null, null, null);
    private static final Column AT = Column.of("at", NeutralType.TIMESTAMP, null, null, null, null, null);
    private static final Column DAY = Column.of("day", NeutralType.DATE, null, null, null, null, null);
    private static final Column BASIC_DAY = Column.of("basic_day", NeutralType.DATE, null, null, null, null, "yyyyMMdd");

    private Connection conn;

    @BeforeAll
    void setUp() throws SQLException {
        String host = System.getenv().getOrDefault("DIALECT_POSTGRES_HOST",
                System.getProperty("dialect.postgres.host", "postgres"));
        conn = DriverManager.getConnection("jdbc:postgresql://" + host + ":5432/testdb", "testuser", "testpw");
        try (Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS pipeline_cursor_src");
            st.execute("CREATE TABLE pipeline_cursor_src (code VARCHAR(10), seq BIGINT, at TIMESTAMP, day DATE, "
                    + "basic_day VARCHAR(8))");
            st.execute("INSERT INTO pipeline_cursor_src VALUES "
                    + "('a', 1, TIMESTAMP '2026-12-01 09:59:59', DATE '2026-12-01', '20261201'), "
                    + "('b', 2, TIMESTAMP '2026-12-01 10:00:00', DATE '2026-12-02', '20261202'), "
                    + "('c', 3, TIMESTAMP '2026-12-01 10:00:01', DATE '2026-12-03', '20261203')");
        }
    }

    @AfterAll
    void tearDown() throws SQLException {
        if (conn == null) return;
        try (Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS pipeline_cursor_src");
        }
        conn.close();
    }

    private List<String> past(Column c, String cursor) throws SQLException {
        RunVariables vars = PipelineCursorStore.carry(new RunVariables(LocalDate.of(2026, 12, 4), null), c, cursor);
        List<Object> params = new ArrayList<>();
        String sql = vars.bind("SELECT code FROM pipeline_cursor_src WHERE " + c.name() + " > ${cursor} ORDER BY code",
                params);
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
        }
        return out;
    }

    @Test
    void aBigintCursorSelectsTheRowsPastIt() throws SQLException {
        assertThat(past(SEQ, "1")).containsExactly("b", "c");
    }

    @Test
    void aTimestampCursorWithZeroSecondsSelectsTheRowsPastIt() throws SQLException {
        assertThat(past(AT, "2026-12-01T10:00:00")).containsExactly("c");
    }

    @Test
    void aDateCursorSelectsTheRowsPastIt() throws SQLException {
        assertThat(past(DAY, "2026-12-01")).containsExactly("b", "c");
    }

    @Test
    void aFormattedDateCursorComparesWithTheSourcesTextColumn() throws SQLException {
        assertThat(past(BASIC_DAY, "2026-12-02")).containsExactly("c");
    }

    @Test
    void theTargetsLargestTimestampKeepsItsSecondsAndComparesWithTheCursor() throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT MAX(at) FROM pipeline_cursor_src WHERE code <> 'c'")) {
            rs.next();
            String largest = PipelineCursorStore.fromTarget(rs.getObject(1)).orElseThrow();

            assertThat(largest).isEqualTo("2026-12-01T10:00:00");
            assertThat(PipelineCursorStore.larger(AT, "2026-12-01T09:59:59", largest)).isEqualTo(largest);
        }
    }
}
