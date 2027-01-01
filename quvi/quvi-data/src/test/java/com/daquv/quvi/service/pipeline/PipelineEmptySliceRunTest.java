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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a slice a response rule ends with no records is allowed, not failed: the Stream loads the other slices,
 * and the run record counts the empty slices, for the Stream and for the run.
 * Rule: DP-I8
 */
class PipelineEmptySliceRunTest {

    private static final List<Column> COLUMNS = List.of(Column.of("code", NeutralType.TEXT, 5, null, null, null, null));

    private static final PipelineDefinition DEF = new PipelineDefinition(null,
            new DbSourceRead(2L, "SELECT code FROM src WHERE indicator = ${value}"),
            List.of(PipelineRunHarness.sliced(
                    PipelineRunHarness.stream("wdi_value", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                    new Slicing(SliceKind.VALUES, null, null, List.of("A", "B", "C")))));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineEmptySliceRunTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void anEmptySliceDoesNotFailTheStreamAndIsCounted() throws SQLException {
        PipelineRun run = h.willBeEmptySlice("013").willFetch("{\"code\":\"b1\"}\n").willBeEmptySlice("013").run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.wdi_value")).containsExactly("b1");
        assertThat(run.getSlicesEmpty()).isEqualTo(2);
        assertThat(h.streamResults.get(0).getSlicesEmpty()).isEqualTo(2);
    }

    @Test
    void aRunWithNoEmptySliceCountsZero() throws SQLException {
        PipelineRun run = h.willFetch("{\"code\":\"a1\"}\n").willFetch("{\"code\":\"b1\"}\n")
                .willFetch("{\"code\":\"c1\"}\n").run(DEF);

        assertThat(run.getSlicesEmpty()).isZero();
    }
}
