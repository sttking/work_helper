package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NumberOverflow;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a Stream whose decimal column rounds or nulls out loads the rows, with the exact text kept in a TEXT
 * column written by PLAIN, and the run's record counts the records rounded and nulled out apart from filtered and
 * quarantined; a Stream with no quarantine allowance succeeds.
 * Rule: DP-I26
 */
class PipelineNumberOverflowRunTest {

    private static final String PAGE = "{\"id\":\"a\",\"v\":0.1234567890125}\n{\"id\":\"b\",\"v\":3.12447292479246E-7}\n"
            + "{\"id\":\"c\",\"v\":1.5}\n{\"id\":\"d\",\"v\":0.0005}\n";

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineNumberOverflowRunTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void roundedAndNulledRecordsLoadAndAreCountedApart() throws SQLException {
        List<Column> columns = List.of(
                Column.of("id", NeutralType.TEXT, 5, null, null, null, null),
                new Column("v", NeutralType.DECIMAL, null, 31, 12, null, null, null, null, null, null,
                        NumberOverflow.ROUND_OR_NULL, new BigDecimal("0.0005")),
                new Column("v_text", NeutralType.TEXT, 60, null, null, null, null, null, null, null, "PLAIN(v)"));
        Stream s = PipelineRunHarness.stream("wdi", SyncMode.FULL_REFRESH_OVERWRITE, columns, List.of("id"), null);

        PipelineRun run = h.willFetch(PAGE).run(PipelineRunHarness.definition(s));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT id || ':' || COALESCE(CAST(v AS VARCHAR(40)), 'NULL') || ':' || v_text FROM demo.wdi ORDER BY id"))
                .containsExactly("a:0.123456789013:0.1234567890125", "b:NULL:0.000000312447292479246",
                        "c:1.500000000000:1.5", "d:0.000500000000:0.0005");
        assertThat(h.result(run, "wdi").getRowsLoaded()).isEqualTo(4L);
        assertThat(h.result(run, "wdi").getRowsRounded()).isEqualTo(1L);
        assertThat(h.result(run, "wdi").getRowsNulled()).isEqualTo(1L);
        assertThat(h.result(run, "wdi").getRowsQuarantined()).isZero();
        assertThat(h.result(run, "wdi").getRowsFiltered()).isZero();
        assertThat(run.getRowsRounded()).isEqualTo(1L);
        assertThat(run.getRowsNulled()).isEqualTo(1L);
        assertThat(h.quarantined).isEmpty();
    }
}
