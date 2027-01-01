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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 한 실행의 Stream 은 따로 싣는다: 한 Stream 이 실패하면 실행은 FAILED 이고 그 Stream 의 대상은 실행 전 그대로지만, 실은
 * Stream 은 실은 대로 남는다.
 * Rule: DP-I3
 */
class PipelineStreamsLoadApartTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineStreamsLoadApartTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void oneFailedStreamFailsTheRunAndTheOtherKeepsItsLoad() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("orders", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                PipelineRunHarness.stream("refunds", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null));
        h.willFetch("{\"code\":\"o1\"}\n").willFetch("{\"code\":\"r1\"}\n").run(def);

        PipelineRun run = h.willFetch("{\"code\":\"o2\"}\n").willFetch("{\"code\":\"toolong\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("refunds").doesNotContain("orders");
        assertThat(h.result(run, "orders").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.result(run, "refunds").getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT code FROM demo.orders")).containsExactly("o2");
        assertThat(h.rows("SELECT code FROM demo.refunds")).containsExactly("r1");
    }
}
