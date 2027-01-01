package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.DbSourceRead;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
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
 * invariant — a value a slice writes may place the run date or the period's start or end: each call carries the value
 * filled for that run, the rows carry the filled value, values that fill to the same text are called once, and any
 * other text of a value stays as written.
 * Rule: DP-I21
 */
class PipelineSliceValueRunVariableTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("asked", NeutralType.TEXT, 20, null, null, PipelineDefinition.SLICE_VALUE, null),
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineSliceValueRunVariableTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aWrittenValueIsFilledWithTheRunDateAndCarriedByItsRows() throws SQLException {
        PipelineDefinition def = sliced("${date:yyyyMMdd:-1}", "y${date:yyyy:-1461}", "plain");

        PipelineRun run = h.willFetch("{\"code\":\"a1\"}\n").willFetch("{\"code\":\"b1\"}\n")
                .willFetch("{\"code\":\"c1\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly("20261130", "y2022", "plain");
        assertThat(h.rows("SELECT asked, code FROM demo.daily_value ORDER BY code"))
                .containsExactly("20261130|a1", "y2022|b1", "plain|c1");
    }

    @Test
    void aWrittenValueIsFilledWithTheBackfilledPeriod() {
        PipelineDefinition def = sliced(SyncMode.FULL_REFRESH_APPEND, "${start:yyyyMMdd}", "${end:yyyyMMdd}");

        PipelineRun run = h.backfill(def, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly("20260301", "20260331");
    }

    @Test
    void valuesThatFillToTheSameTextAreCalledOnce() {
        PipelineDefinition def = sliced("${date:yyyy}", "${date:yyyy:-1}", "${date:yyyy:-365}");

        h.run(def);

        assertThat(h.fetchedValues).containsExactly("2026", "2025");
    }

    private static PipelineDefinition sliced(String... values) {
        return sliced(SyncMode.FULL_REFRESH_OVERWRITE, values);
    }

    private static PipelineDefinition sliced(SyncMode mode, String... values) {
        return new PipelineDefinition(null, new DbSourceRead(2L, "SELECT code FROM src WHERE day = ${value}"),
                List.of(PipelineRunHarness.sliced(
                        PipelineRunHarness.stream("daily_value", mode, COLUMNS, null, null),
                        new Slicing(SliceKind.VALUES, null, null, List.of(values)))));
    }
}
