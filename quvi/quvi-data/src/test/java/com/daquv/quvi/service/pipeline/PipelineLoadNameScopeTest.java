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
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a Stream's load drops a table left beside its target, or puts a set-aside table back in its target's
 * place, only when that Stream's load made it: a table another Stream loads is never dropped or taken, even when its
 * name has the form the load gives the tables it makes (a save refuses such a name; this holds for any definition that
 * reached a run). The Stream fails instead and the other table keeps its rows and its place on the list.
 * Rule: DP-I3
 * Rule: DP-I4
 */
class PipelineLoadNameScopeTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineLoadNameScopeTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aTableAnotherStreamLoadsIsNotDroppedAsALeftover() throws SQLException {
        h.willFetch(line("b", 1)).run(def("sales" + PipelineLoader.FRESH_SUFFIX));

        PipelineRun run = h.willFetch(line("a", 1)).run(def("sales"));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT code FROM demo.sales_qpn")).containsExactly("b");
        assertThat(listed()).contains("sales_qpn");
    }

    @Test
    void aTableAnotherStreamLoadsIsNotPutBackAsASetAsideTable() throws SQLException {
        h.willFetch(line("a", 1)).run(def("sales"));
        h.willFetch(line("b", 1)).run(def("sales" + PipelineLoader.ASIDE_SUFFIX));
        try (Statement st = h.conn.createStatement()) {
            st.execute("DROP TABLE demo.sales");
        }

        PipelineRun run = h.willFetch(line("c", 1)).run(def("sales"));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT code FROM demo.sales_qpo")).containsExactly("b");
        assertThat(listed()).contains("sales_qpo");
    }

    @Test
    void theLoadNamesAreTheTemporaryAndGenerationSuffixes() {
        for (String n : List.of("t_qpn", "t_qps", "t_qpo", "t_qg0", "t_qg9", "T_QPN")) {
            assertThat(PipelineLoader.loadName(n)).as(n).isTrue();
        }
        for (String n : List.of("t", "t_qg", "t_qgx", "qpn", "t_qpn_x")) {
            assertThat(PipelineLoader.loadName(n)).as(n).isFalse();
        }
    }

    private List<String> listed() {
        return h.objects.stream().map(o -> o.getObjectName()).toList();
    }

    private static PipelineDefinition def(String table) {
        return PipelineRunHarness.definition(
                PipelineRunHarness.stream(table, SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null));
    }

    private static String line(String code, long seq) {
        return "{\"code\":\"" + code + "\",\"seq\":" + seq + "}\n";
    }
}
