package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a read of the target that fails is not taken to mean the table is missing: the existence check reports
 * missing only when the database says so, and otherwise fails. A run whose read fails leaves the Stream's table, its
 * place on the Pipeline Object list and its cursor as they were, instead of loading from the start.
 * Rule: DP-I4
 */
class PipelineTableReadErrorTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final PipelineDefinition DEF = PipelineRunHarness.definition(
            PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq"));
    private static final String PROBE = "\"demo\".\"events\" WHERE 1 = 0";

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineTableReadErrorTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aRunWhoseReadOfTheTableFailsKeepsTheTableTheListAndTheCursor() throws SQLException {
        h.willFetch(lines("a", 1, "b", 3)).run(DEF);
        h.targetConnection = c -> FailingConnection.failing(c, sql -> sql.contains(PROBE), "HYT00");

        PipelineRun run = h.willFetch(lines("c", 4)).run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.cursor("events")).isEqualTo("3");
        assertThat(h.objects).anyMatch(o -> "events".equals(o.getObjectName()));
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b");
    }

    @Test
    void anErrorOnATableThatIsThereIsThrownNotReadAsMissing() throws SQLException {
        h.willFetch(lines("a", 1)).run(DEF);
        Connection failing = FailingConnection.failing(h.conn, sql -> sql.contains(PROBE), "HYT00");

        assertThatThrownBy(() -> loader(failing).exists("demo", "events")).isInstanceOf(SQLException.class);
    }

    @Test
    void aMissingTableOrSchemaIsMissing() throws SQLException {
        try (Statement st = h.conn.createStatement()) {
            st.execute("CREATE SCHEMA demo");
        }
        Connection failing = FailingConnection.failing(h.conn, sql -> sql.contains(PROBE), "HYT00");

        assertThat(loader(h.conn).exists("demo", "events")).isFalse();
        assertThat(loader(h.conn).exists("nowhere", "events")).isFalse();
        // 모르는 오류여도 메타데이터에 이름이 없으면 없는 것이다.
        assertThat(loader(failing).exists("demo", "events")).isFalse();
    }

    private PipelineLoader loader(Connection conn) {
        return new PipelineLoader(TargetDialect.POSTGRESQL, conn, new MemoryRegistry());
    }

    private static String lines(Object... codeSeq) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codeSeq.length; i += 2) {
            sb.append("{\"code\":\"").append(codeSeq[i]).append("\",\"seq\":").append(codeSeq[i + 1]).append("}\n");
        }
        return sb.toString();
    }
}
