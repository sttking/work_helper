package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — on an incremental append Stream, backfilling one period again, or replaying any backfill of it, leaves the
 * table as backfilling it once: the rows a backfill of that period loaded are replaced, not loaded a second time. A
 * backfill whose records another run already loaded is refused and leaves the table as it was.
 * Rule: DP-I3
 * Rule: DP-C5
 */
class PipelineBackfillTwiceTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final PipelineDefinition DEF = PipelineRunHarness.definition(
            PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq"));
    private static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 11, 30);

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineBackfillTwiceTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void theSamePeriodBackfilledTwiceIsLoadedOnce() throws SQLException {
        h.willFetch(lines("n", 9)).run(DEF);
        h.willFetch(lines("a", 1, "b", 2)).backfill(DEF, FROM, TO);
        List<String> once = codes();

        PipelineRun again = h.willFetch(lines("a", 1, "b", 2)).backfill(DEF, FROM, TO);

        assertThat(again.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(codes()).isEqualTo(once).containsExactly("a", "b", "n");
    }

    @Test
    void aBackfillThatFetchesMoreReplacesTheEarlierBackfillsRows() throws SQLException {
        h.willFetch(lines("a", 1)).backfill(DEF, FROM, TO);
        h.willFetch(lines("a", 1, "b", 2)).backfill(DEF, FROM, TO);

        assertThat(codes()).containsExactly("a", "b");
    }

    @Test
    void replayingEitherBackfillOfAPeriodLeavesTheTable() throws SQLException {
        PipelineRun first = h.willFetch(lines("a", 1, "b", 2)).backfill(DEF, FROM, TO);
        PipelineRun second = h.willFetch(lines("a", 1, "b", 2)).backfill(DEF, FROM, TO);
        List<String> once = codes();

        h.replayPressed(DEF, second);
        h.replayPressed(DEF, first);

        assertThat(codes()).isEqualTo(once).containsExactly("a", "b");
    }

    @Test
    void anotherPeriodIsLoadedBesideIt() throws SQLException {
        h.willFetch(lines("a", 1)).backfill(DEF, FROM, TO);
        h.willFetch(lines("o", 5)).backfill(DEF, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));

        assertThat(codes()).containsExactly("a", "o");
    }

    @Test
    void aBackfillOfRecordsAnOrdinaryRunLoadedIsRefused() throws SQLException {
        PipelineRun ordinary = h.willFetch(lines("a", 1, "b", 2)).run(DEF);

        PipelineRun backfill = h.willFetch(lines("a", 1)).backfill(DEF, FROM, TO);

        assertThat(backfill.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(backfill.getFailureReason()).contains("실행 " + ordinary.getPipelineRunId());
        assertThat(codes()).containsExactly("a", "b");
    }

    @Test
    void aBackfillOfRecordsABackfillOfAnotherPeriodLoadedIsRefused() throws SQLException {
        h.willFetch(lines("a", 1, "b", 2)).backfill(DEF, FROM, TO);

        PipelineRun overlapping = h.willFetch(lines("b", 2, "c", 3))
                .backfill(DEF, LocalDate.of(2026, 11, 15), LocalDate.of(2026, 12, 15));

        assertThat(overlapping.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(codes()).containsExactly("a", "b");
    }

    private List<String> codes() throws SQLException {
        return h.rows("SELECT code FROM demo.events ORDER BY code");
    }

    private static String lines(Object... codeSeq) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codeSeq.length; i += 2) {
            sb.append("{\"code\":\"").append(codeSeq[i]).append("\",\"seq\":").append(codeSeq[i + 1]).append("}\n");
        }
        return sb.toString();
    }
}
