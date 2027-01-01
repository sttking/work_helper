package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Aggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.AggregateFunction;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a value slice reading several columns of another Stream's table fetches once per distinct combination of
 * them, with an aggregate (MIN, MAX) taken over the rows of each combination, and leaves out the rows where a named
 * column holds no value; a combination with a blank part makes no call; a Stream reading two Streams fetches after both.
 * The rows left out are the same on an engine that takes empty text for null.
 * Rule: DP-I23
 */
class PipelineValuesFromColumnsTest {

    private static final Stream CATALOG = PipelineRunHarness.stream("catalog", SyncMode.FULL_REFRESH_OVERWRITE, List.of(
            Column.of("tbl", NeutralType.TEXT, 20, null, null, null, null),
            Column.of("cycle", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("first_year", NeutralType.TEXT, 4, null, null, null, null),
            Column.of("last_year", NeutralType.TEXT, 4, null, null, null, null),
            Column.of("outcome", NeutralType.TEXT, 10, null, null, null, null)), null, null);

    private static final String CATALOG_ROWS = String.join("\n",
            "{\"tbl\":\"A\",\"cycle\":\"M\",\"first_year\":\"2001\",\"last_year\":\"2010\",\"outcome\":\"x\"}",
            "{\"tbl\":\"A\",\"cycle\":\"M\",\"first_year\":\"1999\",\"last_year\":\"2005\",\"outcome\":\"y\"}",
            "{\"tbl\":\"A\",\"cycle\":\"Q\",\"first_year\":\"2003\",\"last_year\":\"2004\",\"outcome\":null}",
            "{\"tbl\":\"B\",\"cycle\":\"M\",\"first_year\":\"2000\",\"last_year\":\"2002\",\"outcome\":\"z\"}",
            "{\"tbl\":\"B\",\"cycle\":\"Q\",\"first_year\":\"2000\",\"last_year\":\"2002\",\"outcome\":\"  \"}",
            "{\"tbl\":\"  \",\"cycle\":\"M\",\"first_year\":\"2000\",\"last_year\":\"2002\",\"outcome\":\"w\"}") + "\n";

    private static final List<Column> SERIES_COLUMNS = List.of(
            Column.of("tbl", NeutralType.TEXT, 20, null, null, "${value.tbl}", null),
            Column.of("lo", NeutralType.TEXT, 4, null, null, "${value.lo}", null),
            Column.of("amount", NeutralType.TEXT, 10, null, null, null, null));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineValuesFromColumnsTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    private static PipelineDefinition def(ValuesFrom from) {
        Stream series = PipelineRunHarness.sliced(
                PipelineRunHarness.stream("series", SyncMode.FULL_REFRESH_OVERWRITE, SERIES_COLUMNS, null, null),
                new Slicing(SliceKind.VALUES, null, null, null, from));
        return new PipelineDefinition(null, new DbSourceRead(2L, "SELECT 1"), List.of(series, CATALOG));
    }

    @Test
    void fetchesOncePerDistinctPairWithItsAggregatesOverTheRowsThatHoldTheCondition() throws SQLException {
        PipelineDefinition def = def(new ValuesFrom("catalog", null, List.of("tbl", "cycle"),
                List.of(new Aggregate(AggregateFunction.MIN, "first_year", "lo"),
                        new Aggregate(AggregateFunction.MAX, "last_year", "hi")), List.of("outcome")));

        PipelineRun run = h.willFetch(CATALOG_ROWS).willFetch("{\"amount\":\"1\"}\n").willFetch("{\"amount\":\"2\"}\n")
                .run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedVariables.subList(1, h.fetchedVariables.size())).containsExactly(
                Map.of("value.tbl", "A", "value.cycle", "M", "value.lo", "1999", "value.hi", "2010"),
                Map.of("value.tbl", "B", "value.cycle", "M", "value.lo", "2000", "value.hi", "2002"));
        assertThat(h.rows("SELECT tbl, lo, amount FROM demo.series ORDER BY amount"))
                .containsExactly("A|1999|1", "B|2000|2");
    }

    @Test
    void aPairWithoutAggregateIsReadOnceHoweverManyRowsHoldIt() throws SQLException {
        PipelineDefinition def = def(new ValuesFrom("catalog", null, List.of("tbl", "cycle"), null, null));

        PipelineRun run = h.willFetch(CATALOG_ROWS).willFetch("{\"amount\":\"1\"}\n").willFetch("{\"amount\":\"2\"}\n")
                .willFetch("{\"amount\":\"3\"}\n").willFetch("{\"amount\":\"4\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedVariables.subList(1, h.fetchedVariables.size())).extracting(
                v -> v.get("value.tbl") + v.get("value.cycle")).containsExactly("AM", "AQ", "BM", "BQ");
    }

    @Test
    void aConditionThatNoRowHoldsFailsTheStream() throws SQLException {
        PipelineDefinition def = def(new ValuesFrom("catalog", "tbl", null, null, List.of("outcome")));

        PipelineRun run = h.willFetch(
                "{\"tbl\":\"A\",\"cycle\":\"M\",\"first_year\":\"2001\",\"last_year\":\"2010\",\"outcome\":null}\n").run(def);

        assertThat(h.result(run, "catalog").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.result(run, "series").getState()).isEqualTo(PipelineRunState.FAILED);
    }

    // H2 의 Oracle mode 는 Oracle 처럼 빈 글을 NULL 로 본다.
    @ParameterizedTest
    @CsvSource({"ORACLE, Oracle", "MSSQL, MSSQLServer", "POSTGRESQL, PostgreSQL"})
    void readsTheRowsThatHoldTextWhetherOrNotEmptyTextIsNull(TargetDialect dialect, String mode) throws SQLException {
        String table = dialect.qualified(null, "catalog");
        String sql = PipelineLoader.valuesStatement(dialect, null, "catalog",
                new ValuesFrom("catalog", null, List.of("tbl"), null, List.of("outcome")), Set.of("tbl", "outcome"));
        List<String> read = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:;MODE=" + mode);
             Statement st = c.createStatement()) {
            st.execute("CREATE TABLE " + table + " (" + dialect.quote("tbl") + " VARCHAR(20), "
                    + dialect.quote("outcome") + " VARCHAR(10))");
            st.execute("INSERT INTO " + table + " VALUES ('A', 'x'), ('B', 'y'), ('B', 'z'), ('C', ''), ('D', '  '), "
                    + "('E', NULL), ('', 'x'), ('  ', 'x'), (NULL, 'x')");
            try (ResultSet rs = st.executeQuery(sql)) {
                while (rs.next()) read.add(rs.getString(1));
            }
        }

        assertThat(read).containsExactly("A", "B");
    }
}
