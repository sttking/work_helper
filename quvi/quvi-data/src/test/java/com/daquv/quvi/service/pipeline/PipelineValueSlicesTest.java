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
 * invariant — 값 목록으로 나눠 받는 Stream 은 값마다 한 번 받아 모든 값의 레코드를 테이블 하나에 싣고, 각 행은 자기를 받은 값을
 * 칸으로 든다. replay 는 원본만으로 그 값을 다시 싣고, 값 하나라도 받지 못하면 Stream 이 실패해 테이블은 실행 전 그대로다.
 * Rule: DP-I21
 */
class PipelineValueSlicesTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("indicator", NeutralType.TEXT, 20, null, null, PipelineDefinition.SLICE_VALUE, null),
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null));

    private static final PipelineDefinition DEF = new PipelineDefinition(null,
            new DbSourceRead(2L, "SELECT code FROM src WHERE indicator = ${value}"),
            List.of(PipelineRunHarness.sliced(
                    PipelineRunHarness.stream("wdi_value", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                    new Slicing(SliceKind.VALUES, null, null, List.of("FR.INR.LEND", "FR.INR.DPST")))));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineValueSlicesTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void eachValueIsFetchedOnceAndAllLoadIntoOneTableCarryingTheirValue() throws SQLException {
        PipelineRun run = h.willFetch("{\"code\":\"a1\"}\n{\"code\":\"a2\"}\n").willFetch("{\"code\":\"b1\"}\n").run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly("FR.INR.LEND", "FR.INR.DPST");
        assertThat(h.rows("SELECT indicator, code FROM demo.wdi_value ORDER BY code"))
                .containsExactly("FR.INR.LEND|a1", "FR.INR.LEND|a2", "FR.INR.DPST|b1");
    }

    @Test
    void replayCarriesEachPagesValueFromTheKeptRaw() throws SQLException {
        PipelineRun first = h.willFetch("{\"code\":\"a1\"}\n").willFetch("{\"code\":\"b1\"}\n").run(DEF);
        h.fetchedValues.clear();

        PipelineRun replay = h.replay(DEF, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).isEmpty();
        assertThat(h.rows("SELECT indicator, code FROM demo.wdi_value ORDER BY code"))
                .containsExactly("FR.INR.LEND|a1", "FR.INR.DPST|b1");
    }

    @Test
    void oneValueThatFailsFailsTheStreamAndKeepsTheTable() throws SQLException {
        h.willFetch("{\"code\":\"a1\"}\n").willFetch("{\"code\":\"b1\"}\n").run(DEF);

        PipelineRun run = h.willFetch("{\"code\":\"a9\"}\n").willFetchThenStop("{\"code\":\"b9\"}\n").run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT indicator, code FROM demo.wdi_value ORDER BY code"))
                .containsExactly("FR.INR.LEND|a1", "FR.INR.DPST|b1");
    }
}
