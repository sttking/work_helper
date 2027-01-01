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
 * invariant — a slice of written values marked first with records is called one value at a time in the written order
 * and stops after the first value that returned a record: the values before it are empty slices, counted and not
 * failed, the values after it are never called, and the table holds that one value's records. When no value returns a
 * record the Stream ends as one whose every slice was empty. A replay loads the same value's records from the kept
 * raw, calling nothing. A value that fails still fails the Stream and keeps the table.
 * Rule: DP-I21
 */
class PipelineFirstSliceWithRecordsTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("asked", NeutralType.TEXT, 20, null, null, PipelineDefinition.SLICE_VALUE, null),
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null));

    private static final PipelineDefinition DEF = definition(Boolean.TRUE);

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineFirstSliceWithRecordsTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void theFetchStopsAfterTheFirstValueThatReturnedARecord() throws SQLException {
        // 하루 전은 응답 규칙이 빈 결과로 끝내고, 이틀 전은 레코드 없는 쪽으로 답한다.
        PipelineRun run = h.willBeEmptySlice("013").willFetch("").willFetch("{\"code\":\"c1\"}\n{\"code\":\"c2\"}\n")
                .willFetch("{\"code\":\"d1\"}\n").run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly("20261130", "20261129", "20261128");
        assertThat(h.rows("SELECT asked, code FROM demo.daily_value ORDER BY code"))
                .containsExactly("20261128|c1", "20261128|c2");
        assertThat(h.streamResults.get(0).getSlicesEmpty()).isEqualTo(2);
        assertThat(run.getSlicesEmpty()).isEqualTo(2);
    }

    @Test
    void withoutTheMarkEveryValueIsCalledAndLoaded() throws SQLException {
        PipelineRun run = h.willFetch("").willFetch("{\"code\":\"b1\"}\n").willFetch("{\"code\":\"c1\"}\n")
                .willFetch("{\"code\":\"d1\"}\n").run(definition(null));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).hasSize(4);
        assertThat(h.rows("SELECT code FROM demo.daily_value ORDER BY code")).containsExactly("b1", "c1", "d1");
        assertThat(run.getSlicesEmpty()).isZero();
    }

    @Test
    void whenNoValueReturnsARecordTheStreamEndsAsOneWhoseEverySliceWasEmpty() throws SQLException {
        h.willFetch("{\"code\":\"a1\"}\n").run(DEF);
        PipelineRun run = h.willFetch("").willBeEmptySlice("013").willFetch("").willFetch("").run(DEF);

        assertThat(h.fetchedValues).hasSize(5);
        assertThat(run.getSlicesEmpty()).isEqualTo(4);
        try (PipelineRunHarness unmarked = new PipelineRunHarness()) {
            PipelineDefinition all = definition(null);
            unmarked.willFetch("{\"code\":\"a1\"}\n").willFetch("").willFetch("").willFetch("").run(all);
            PipelineRun same = unmarked.willFetch("").willBeEmptySlice("013").willFetch("").willFetch("").run(all);

            assertThat(run.getState()).isEqualTo(same.getState());
            assertThat(h.rows("SELECT code FROM demo.daily_value"))
                    .isEqualTo(unmarked.rows("SELECT code FROM demo.daily_value"));
        }
    }

    @Test
    void replayLoadsTheSameValueFromTheKeptRawAndCallsNothing() throws SQLException {
        PipelineRun first = h.willFetch("").willFetch("{\"code\":\"b1\"}\n").run(DEF);
        h.fetchedValues.clear();
        h.willFetch("{\"code\":\"z9\"}\n");

        PipelineRun replay = h.replay(DEF, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).isEmpty();
        assertThat(h.rows("SELECT asked, code FROM demo.daily_value")).containsExactly("20261129|b1");
    }

    @Test
    void aValueThatFailsBeforeAnyRecordFailsTheStreamAndKeepsTheTable() throws SQLException {
        h.willFetch("{\"code\":\"a1\"}\n").run(DEF);

        PipelineRun run = h.willFetch("").willFetchThenStop().willFetch("{\"code\":\"c9\"}\n").run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT asked, code FROM demo.daily_value")).containsExactly("20261130|a1");
    }

    private static PipelineDefinition definition(Boolean firstWithRecords) {
        return new PipelineDefinition(null, new DbSourceRead(2L, "SELECT code FROM src WHERE day = ${value}"),
                List.of(PipelineRunHarness.sliced(
                        PipelineRunHarness.stream("daily_value", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                        new Slicing(SliceKind.VALUES, null, null, List.of("${date:yyyyMMdd:-1}", "${date:yyyyMMdd:-2}",
                                "${date:yyyyMMdd:-3}", "${date:yyyyMMdd:-4}"), null, null, firstWithRecords))));
    }
}
