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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a Stream with several slices fetches once per combination of them, each call carrying every slice's value,
 * and loads them all into its one table with each row carrying the values it was fetched with; replay carries them again
 * from the kept raw; and a product beyond the deployment's value cap fails before any call and leaves the table as it was.
 * Rule: DP-I21
 */
class PipelineValueSliceProductTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("market", NeutralType.TEXT, 20, null, null, "${value.market}", null),
            Column.of("grade", NeutralType.TEXT, 20, null, null, "${value.grade}", null),
            Column.of("price", NeutralType.TEXT, 10, null, null, null, null));

    private static final Slicing MARKETS = new Slicing(SliceKind.VALUES, null, null, List.of("m1", "m2"), null, "market");
    private static final Slicing GRADES = new Slicing(SliceKind.VALUES, null, null, List.of("g1", "g2", "g3"), null,
            "grade");

    private static final PipelineDefinition DEF = new PipelineDefinition(null,
            new DbSourceRead(2L, "SELECT price FROM src WHERE market = ${value.market} AND grade = ${value.grade}"),
            List.of(PipelineRunHarness.slicedBy(
                    PipelineRunHarness.stream("price", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                    MARKETS, GRADES)));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineValueSliceProductTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    private PipelineRun runWithSixPrices() {
        for (int i = 1; i <= 6; i++) h.willFetch("{\"price\":\"" + i + "\"}\n");
        return h.run(DEF);
    }

    @Test
    void fetchesOncePerCombinationAndEachRowCarriesItsValues() throws SQLException {
        PipelineRun run = runWithSixPrices();

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedVariables).containsExactly(
                Map.of("value.market", "m1", "value.grade", "g1"), Map.of("value.market", "m1", "value.grade", "g2"),
                Map.of("value.market", "m1", "value.grade", "g3"), Map.of("value.market", "m2", "value.grade", "g1"),
                Map.of("value.market", "m2", "value.grade", "g2"), Map.of("value.market", "m2", "value.grade", "g3"));
        assertThat(h.rows("SELECT market, grade, price FROM demo.price ORDER BY price"))
                .containsExactly("m1|g1|1", "m1|g2|2", "m1|g3|3", "m2|g1|4", "m2|g2|5", "m2|g3|6");
    }

    @Test
    void replayCarriesEveryValueFromTheKeptRaw() throws SQLException {
        PipelineRun first = runWithSixPrices();
        h.fetchedVariables.clear();

        PipelineRun replay = h.replay(DEF, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedVariables).isEmpty();
        assertThat(h.rows("SELECT market, grade, price FROM demo.price ORDER BY price"))
                .containsExactly("m1|g1|1", "m1|g2|2", "m1|g3|3", "m2|g1|4", "m2|g2|5", "m2|g3|6");
    }

    @Test
    void aProductBeyondTheCapFailsBeforeAnyCallAndKeepsTheTable() throws SQLException {
        runWithSixPrices();
        h.fetchedVariables.clear();
        h.runner.setStreamMaxValues(5);

        PipelineRun run = h.run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("상한");
        assertThat(h.fetchedVariables).isEmpty();
        assertThat(h.rows("SELECT COUNT(*) FROM demo.price")).containsExactly("6");
    }

    @Test
    void aPeriodSliceMultipliesWithAValueSlice() throws SQLException {
        List<Column> columns = List.of(
                Column.of("market", NeutralType.TEXT, 20, null, null, "${value}", null),
                Column.of("price", NeutralType.TEXT, 10, null, null, null, null));
        PipelineDefinition def = new PipelineDefinition(null,
                new DbSourceRead(2L, "SELECT price FROM src WHERE d = ${start:yyyyMMdd} AND market = ${value}"),
                List.of(PipelineRunHarness.slicedBy(
                        PipelineRunHarness.stream("price", SyncMode.FULL_REFRESH_APPEND, columns, null, null),
                        new Slicing(SliceKind.PERIOD, 1, null),
                        new Slicing(SliceKind.VALUES, null, null, List.of("m1", "m2")))));
        for (int i = 1; i <= 4; i++) h.willFetch("{\"price\":\"" + i + "\"}\n");

        PipelineRun run = h.backfill(def, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 2));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedValues).containsExactly("m1", "m2", "m1", "m2");
        assertThat(h.rows("SELECT market, price FROM demo.price ORDER BY price"))
                .containsExactly("m1|1", "m2|2", "m1|3", "m2|4");
    }
}
