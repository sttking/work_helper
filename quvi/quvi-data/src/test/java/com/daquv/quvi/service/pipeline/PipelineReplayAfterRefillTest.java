package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — on an incremental append Stream, replaying a run whose records a later run loaded again is refused and
 * leaves the table as it was, as is one whose records a backfill loaded; a replay whose records no other run loaded
 * still loads.
 * Rule: DP-I3
 * Rule: DP-C5
 */
class PipelineReplayAfterRefillTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final PipelineDefinition DEF = PipelineRunHarness.definition(
            PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq"));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineReplayAfterRefillTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aRunFromBeforeAResetIsRefusedAndTheResetIsNot() throws SQLException {
        PipelineRun first = h.willFetch(lines("a", 1)).run(DEF);
        PipelineRun reset = h.willFetch(lines("a", 1, "b", 2)).press(DEF, PipelineRunTrigger.RESET, "events");

        PipelineRun replay = h.replayPressed(DEF, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(replay.getFailureReason()).contains("실행 " + reset.getPipelineRunId());
        assertThat(codes()).containsExactly("a", "b");
        assertThat(h.replayPressed(DEF, reset).getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(codes()).containsExactly("a", "b");
    }

    @Test
    void aRunWhoseRecordsWereFetchedAgainIntoARecreatedTableIsRefused() throws SQLException {
        PipelineRun first = h.willFetch(lines("a", 1, "b", 2)).run(DEF);
        PipelineRun second = h.willFetch(lines("c", 3)).run(DEF);
        dropEvents();
        h.replayPressed(DEF, first);
        PipelineRun refill = h.willFetch(lines("a", 1, "b", 2, "c", 3, "d", 4)).run(DEF);

        assertThat(h.replayPressed(DEF, second).getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.replayPressed(DEF, first).getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(codes()).containsExactly("a", "b", "c", "d");
        assertThat(h.replayPressed(DEF, refill).getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(codes()).containsExactly("a", "b", "c", "d");
    }

    @Test
    void aFailedRunWhoseRecordsTheNextRunLoadedIsRefused() throws SQLException {
        PipelineRun failed = h.willFetch(lines("a", 1, "toolong", 2)).run(DEF);
        assertThat(failed.getState()).isEqualTo(PipelineRunState.FAILED);
        h.willFetch(lines("a", 1, "b", 2)).run(DEF);
        PipelineDefinition fixed = PipelineRunHarness.definition(PipelineRunHarness.stream("events",
                SyncMode.INCREMENTAL_APPEND, List.of(Column.of("code", NeutralType.TEXT, 50, null, null, null, null),
                        COLUMNS.get(1)), null, "seq"));

        assertThat(h.replayPressed(fixed, failed).getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(codes()).containsExactly("a", "b");
    }

    @Test
    void lostRunsAreReplayedIntoARecreatedTableInEitherOrder() throws SQLException {
        PipelineRun first = h.willFetch(lines("a", 1, "b", 2)).run(DEF);
        PipelineRun second = h.willFetch(lines("c", 3)).run(DEF);
        dropEvents();

        h.replayPressed(DEF, second);
        PipelineRun replay = h.replayPressed(DEF, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(codes()).containsExactly("a", "b", "c");
    }

    @Test
    void aLaterBackfillOfAnEarlierPeriodDoesNotRefuseTheReplay() throws SQLException {
        PipelineRun first = h.willFetch(lines("n", 9)).run(DEF);
        h.willFetch(lines("a", 1)).backfill(DEF, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));

        assertThat(h.replayPressed(DEF, first).getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(codes()).containsExactly("a", "n");
    }

    @Test
    void aRunWhoseRecordsABackfillLoadedIntoARecreatedTableIsRefused() throws SQLException {
        PipelineRun first = h.willFetch(lines("a", 1)).run(DEF);
        dropEvents();
        PipelineRun backfill = h.willFetch(lines("a", 1))
                .backfill(DEF, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
        assertThat(backfill.getState()).isEqualTo(PipelineRunState.SUCCEEDED);

        PipelineRun replay = h.replayPressed(DEF, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(replay.getFailureReason()).contains("실행 " + backfill.getPipelineRunId());
        assertThat(codes()).containsExactly("a");
    }

    private List<String> codes() throws SQLException {
        return h.rows("SELECT code FROM demo.events ORDER BY code");
    }

    private void dropEvents() throws SQLException {
        try (Statement st = h.conn.createStatement()) {
            st.execute("DROP TABLE demo.events");
        }
    }

    private static String lines(Object... codeSeq) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codeSeq.length; i += 2) {
            sb.append("{\"code\":\"").append(codeSeq[i]).append("\",\"seq\":").append(codeSeq[i + 1]).append("}\n");
        }
        return sb.toString();
    }
}
