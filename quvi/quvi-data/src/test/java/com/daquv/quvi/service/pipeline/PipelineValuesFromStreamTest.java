package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.DbSourceRead;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ValuesFrom;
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
 * invariant — a Stream whose values come from another Stream's column fetches after that Stream has loaded in the same
 * run, once per distinct value its table holds then; where that Stream failed in the run it does not fetch and its table
 * stays as it was; where that Stream is not part of the run it reads the table as it stands; and a column with no value
 * (blank text is no value) or more values than the deployment's cap fails it rather than load from none or call without
 * bound.
 * Rule: DP-I23
 */
class PipelineValuesFromStreamTest {

    private static final Stream INDICATORS = PipelineRunHarness.stream("wdi_indicator", SyncMode.FULL_REFRESH_OVERWRITE,
            List.of(Column.of("code", NeutralType.TEXT, 20, null, null, null, null)), null, null);

    private static final List<Column> VALUE_COLUMNS = List.of(
            Column.of("indicator", NeutralType.TEXT, 20, null, null, PipelineDefinition.SLICE_VALUE, null),
            Column.of("amount", NeutralType.TEXT, 10, null, null, null, null));

    private static final Slicing FROM_INDICATORS = new Slicing(SliceKind.VALUES, null, null, null,
            new ValuesFrom("wdi_indicator", "code"));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineValuesFromStreamTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    // 값을 읽는 Stream 을 먼저 적어도 읽히는 Stream 이 먼저 받는다.
    private static PipelineDefinition def(SyncMode valuesMode) {
        Stream values = PipelineRunHarness.sliced(
                PipelineRunHarness.stream("wdi_value", valuesMode, VALUE_COLUMNS, null, null), FROM_INDICATORS);
        return new PipelineDefinition(null, new DbSourceRead(2L, "SELECT * FROM src WHERE indicator = ${value}"),
                List.of(values, INDICATORS));
    }

    @Test
    void readsTheValuesTheOtherStreamLoadedInThisRun() throws SQLException {
        PipelineDefinition def = def(SyncMode.FULL_REFRESH_OVERWRITE);
        h.willFetch("{\"code\":\"B\"}\n{\"code\":\"A\"}\n{\"code\":\"A\"}\n")
                .willFetch("{\"amount\":\"1\"}\n").willFetch("{\"amount\":\"2\"}\n").run(def);
        h.fetchedValues.clear();

        PipelineRun run = h.willFetch("{\"code\":\"A\"}\n{\"code\":\"C\"}\n")
                .willFetch("{\"amount\":\"3\"}\n").willFetch("{\"amount\":\"4\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly(null, "A", "C");
        assertThat(h.rows("SELECT indicator, amount FROM demo.wdi_value ORDER BY amount"))
                .containsExactly("A|3", "C|4");
    }

    @Test
    void doesNotFetchWhenTheOtherStreamFailedInThisRun() throws SQLException {
        PipelineDefinition def = def(SyncMode.FULL_REFRESH_OVERWRITE);
        h.willFetch("{\"code\":\"A\"}\n").willFetch("{\"amount\":\"1\"}\n").run(def);
        h.fetchedValues.clear();

        PipelineRun run = h.willFetchThenStop("{\"code\":\"Z\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(run, "wdi_value").getState()).isEqualTo(PipelineRunState.SKIPPED);
        assertThat(h.result(run, "wdi_value").getFailureReason()).contains("wdi_indicator");
        assertThat(h.fetchedValues).containsExactly((String) null);
        assertThat(h.rows("SELECT indicator, amount FROM demo.wdi_value")).containsExactly("A|1");
    }

    @Test
    void readsTheTableAsItStandsWhenTheOtherStreamIsNotInTheRun() throws SQLException {
        PipelineDefinition def = def(SyncMode.FULL_REFRESH_APPEND);
        h.willFetch("{\"code\":\"A\"}\n{\"code\":\"B\"}\n")
                .willFetch("{\"amount\":\"1\"}\n").willFetch("{\"amount\":\"2\"}\n").run(def);
        h.fetchedValues.clear();

        // backfill 은 full refresh overwrite Stream 을 건너뛴다 — 값 목록 Stream 은 이 실행에 들지 않는다.
        PipelineRun run = h.willFetch("{\"amount\":\"7\"}\n").willFetch("{\"amount\":\"8\"}\n")
                .backfill(def, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 1));

        assertThat(h.result(run, "wdi_indicator").getState()).isEqualTo(PipelineRunState.SKIPPED);
        assertThat(h.result(run, "wdi_value").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly("A", "B");
    }

    @Test
    void aColumnWithNoValueFailsTheStream() throws SQLException {
        PipelineDefinition def = def(SyncMode.FULL_REFRESH_OVERWRITE);

        PipelineRun run = h.willFetch("{\"code\":null}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(run, "wdi_indicator").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.result(run, "wdi_value").getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.fetchedValues).containsExactly((String) null);
    }

    @Test
    void aColumnHoldingOnlyBlankTextFailsTheStream() throws SQLException {
        PipelineDefinition def = def(SyncMode.FULL_REFRESH_OVERWRITE);

        PipelineRun run = h.willFetch("{\"code\":\"\"}\n{\"code\":\"  \"}\n").run(def);

        assertThat(h.result(run, "wdi_indicator").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT COUNT(*) FROM demo.wdi_indicator WHERE code IS NOT NULL")).containsExactly("2");
        assertThat(h.result(run, "wdi_value").getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.fetchedValues).containsExactly((String) null);
    }

    @Test
    void blankTextIsNoSliceAndNoValueTowardTheCap() throws SQLException {
        h.runner.setStreamMaxValues(1);

        PipelineRun run = h.willFetch("{\"code\":\"\"}\n{\"code\":\"A\"}\n")
                .willFetch("{\"amount\":\"1\"}\n").run(def(SyncMode.FULL_REFRESH_OVERWRITE));

        assertThat(h.result(run, "wdi_value").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly(null, "A");
    }

    @Test
    void moreValuesThanTheCapFailTheStreamWithoutFetching() throws SQLException {
        h.runner.setStreamMaxValues(1);

        PipelineRun run = h.willFetch("{\"code\":\"A\"}\n{\"code\":\"B\"}\n").run(def(SyncMode.FULL_REFRESH_OVERWRITE));

        assertThat(h.result(run, "wdi_value").getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(run, "wdi_value").getFailureReason()).contains("1개");
        assertThat(h.fetchedValues).containsExactly((String) null);
    }

    @Test
    void aReplayFetchesNothingAndWaitsForNoStream() throws SQLException {
        PipelineDefinition def = def(SyncMode.FULL_REFRESH_OVERWRITE);
        PipelineRun first = h.willFetch("{\"code\":\"A\"}\n").willFetch("{\"amount\":\"1\"}\n").run(def);
        h.fetchedValues.clear();

        PipelineRun replay = h.replay(def, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.result(replay, "wdi_value").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).isEmpty();
        assertThat(h.rows("SELECT indicator, amount FROM demo.wdi_value")).containsExactly("A|1");
    }
}
