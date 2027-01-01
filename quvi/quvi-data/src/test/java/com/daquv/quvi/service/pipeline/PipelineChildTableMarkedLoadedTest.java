package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a run that loads a Stream marks every table of it, its own table and each child table, present with the
 * row count of what it loaded and the time of that load.
 * Rule: DP-I4
 */
class PipelineChildTableMarkedLoadedTest {

    private static final Stream ORDERS = new Stream("sales_order", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
            List.of(Column.of("order_no", NeutralType.TEXT, 10, null, null, null, null)),
            List.of("order_no"), null, null, null, null, null, null, null,
            List.of(new Child("lines", "sales_line",
                    List.of(Column.of("sku", NeutralType.TEXT, 10, null, null, null, null)), null)),
            null);
    private static final PipelineDefinition DEF = PipelineRunHarness.definition(ORDERS);

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineChildTableMarkedLoadedTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aLoadMarksTheStreamTableAndItsChildTable() {
        PipelineRun run = h.willFetch("""
                {"order_no":"A1","lines":[{"sku":"S1"},{"sku":"S2"}]}
                {"order_no":"A2","lines":[{"sku":"S3"}]}
                """).run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        PipelineObject order = object("sales_order");
        PipelineObject line = object("sales_line");
        assertThat(order.getRowCount()).isEqualTo(2L);
        assertThat(line.getRowCount()).isEqualTo(3L);
        for (PipelineObject o : List.of(order, line)) {
            assertThat(o.getPresent()).isTrue();
            assertThat(o.getLastLoadAt()).isNotNull();
        }
    }

    private PipelineObject object(String table) {
        return h.objects.stream().filter(o -> table.equals(o.getObjectName())).findFirst().orElseThrow();
    }
}
