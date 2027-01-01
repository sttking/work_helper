package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.JoinKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NamedExpression;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.OrderItem;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepAggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepFunction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — the steps a Stream's definition lists run over every record the Stream fetched in the run, after the row
 * filter and before the columns, and what they leave is what loads: the four shapes of transform a general loader does
 * between records (keep a key when its newest record holds a condition, add up a group and number what is left, join a
 * list to another Stream's, unite two lists, take the nearest earlier match of a range) load the same rows as the loader
 * that did them in code. A record a step leaves out is counted as filtered, not quarantined, and a record a step cannot
 * evaluate is quarantined naming the step.
 * Rule: DP-I31
 */
class PipelineRecordStepsRunTest {

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineRecordStepsRunTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    static OrderItem desc(String expression) {
        return new OrderItem(expression, true);
    }

    static OrderItem asc(String expression) {
        return new OrderItem(expression, null);
    }

    static RecordStep keepKeysWhere(List<String> key, List<OrderItem> order, String condition) {
        return new RecordStep(StepKind.KEEP_KEYS_WHERE, key, order, null, null, null, condition, null, null, null);
    }

    static RecordStep latest(List<String> key, List<OrderItem> order) {
        return new RecordStep(StepKind.LATEST_PER_KEY, key, order, null, null, null, null, null, null, null);
    }

    static RecordStep number(List<String> key, List<OrderItem> order, String name) {
        return new RecordStep(StepKind.NUMBER_WITHIN_KEY, key, order, name, null, null, null, null, null, null);
    }

    static RecordStep group(List<NamedExpression> keys, List<StepAggregate> aggregates) {
        return new RecordStep(StepKind.GROUP, null, null, null, keys, aggregates, null, null, null, null);
    }

    static RecordStep join(String other, JoinKind kind, String condition, List<NamedExpression> fields) {
        return new RecordStep(StepKind.JOIN, null, null, null, null, null, condition, other, kind, fields);
    }

    static RecordStep union(String other) {
        return new RecordStep(StepKind.UNION, null, null, null, null, null, null, other, null, null);
    }

    private static Column text(String name) {
        return Column.of(name, NeutralType.TEXT, 40, null, null, null, null);
    }

    @Test
    void keepsEveryVersionOfTheCompaniesWhoseNewestVersionHoldsTheCondition() throws SQLException {
        Stream corps = PipelineRunHarness.stepped(
                PipelineRunHarness.stream("listed_corps", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(text("corp"), text("mkt"), text("last_dt")), null, null),
                keepKeysWhere(List.of("corp"), List.of(desc("last_dt"), desc("fst_dt")), "mkt IN ('Y', 'K', 'N')"));

        PipelineRun run = h.willFetch("{\"corp\":\"a\",\"mkt\":\"Y\",\"last_dt\":\"20200101\",\"fst_dt\":\"20190101\"}\n"
                + "{\"corp\":\"a\",\"mkt\":\"E\",\"last_dt\":\"20190101\",\"fst_dt\":\"20190101\"}\n"
                + "{\"corp\":\"b\",\"mkt\":\"E\",\"last_dt\":\"20200101\",\"fst_dt\":\"20190101\"}\n"
                + "{\"corp\":\"b\",\"mkt\":\"K\",\"last_dt\":\"20180101\",\"fst_dt\":\"20190101\"}\n"
                + "{\"corp\":\"c\",\"mkt\":\"K\",\"last_dt\":\"20200101\",\"fst_dt\":\"20200101\"}\n"
                + "{\"corp\":\"c\",\"mkt\":\"E\",\"last_dt\":\"20200101\",\"fst_dt\":\"20190101\"}\n")
                .run(PipelineRunHarness.definition(corps));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT corp || ':' || mkt FROM demo.listed_corps ORDER BY corp, mkt"))
                .containsExactly("a:E", "a:Y", "c:E", "c:K");
        assertThat(h.result(run, "listed_corps").getRowsFetched()).isEqualTo(6L);
        assertThat(h.result(run, "listed_corps").getRowsFiltered()).isEqualTo(2L);
        assertThat(h.result(run, "listed_corps").getRowsQuarantined()).isZero();
    }

    @Test
    void addsUpAGroupAndNumbersTheRowsThatAreLeft() throws SQLException {
        Stream sales = PipelineRunHarness.stepped(
                PipelineRunHarness.stream("window_sale", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(text("race"), text("win"), Column.of("total", NeutralType.INTEGER, null, null, null, null, null),
                                Column.of("ord_no", NeutralType.INTEGER, null, null, null, null, null)), null, null),
                group(List.of(new NamedExpression("race", "race"), new NamedExpression("win", "win")),
                        List.of(new StepAggregate(StepFunction.SUM, "amt", "total"))),
                number(List.of("race"), List.of(asc("win")), "ord_no"));

        PipelineRun run = h.willFetch("{\"race\":\"r1\",\"win\":\"b\",\"amt\":10}\n{\"race\":\"r1\",\"win\":\"a\",\"amt\":1}\n"
                + "{\"race\":\"r1\",\"win\":\"b\",\"amt\":\"5\"}\n{\"race\":\"r2\",\"win\":\"a\",\"amt\":7}\n")
                .run(PipelineRunHarness.definition(sales));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT race || ':' || win || ':' || total || ':' || ord_no FROM demo.window_sale ORDER BY race, win"))
                .containsExactly("r1:a:1:1", "r1:b:15:2", "r2:a:7:1");
    }

    @Test
    void joinsAListToAnotherStreamsAndLeavesOutTheRowsWithNoMatch() throws SQLException {
        Stream items = PipelineRunHarness.stream("items", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(text("code"), text("name")), null, null);
        Stream values = PipelineRunHarness.stepped(
                PipelineRunHarness.stream("item_values", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(text("code"), text("amount"), text("item_name")), null, null),
                join("items", JoinKind.INNER, "this.code = other.code",
                        List.of(new NamedExpression("item_name", "other.name"))));

        PipelineRun run = h.willFetch("{\"code\":\"1\",\"name\":\"one\"}\n{\"code\":\"2\",\"name\":\"two\"}\n")
                .willFetch("{\"code\":\"1\",\"amount\":\"10\"}\n{\"code\":\"title\",\"amount\":null}\n"
                        + "{\"code\":\"2\",\"amount\":\"20\"}\n{\"code\":null,\"amount\":\"30\"}\n")
                .run(PipelineRunHarness.definition(items, values));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code || ':' || amount || ':' || item_name FROM demo.item_values ORDER BY code"))
                .containsExactly("1:10:one", "2:20:two");
        assertThat(h.result(run, "item_values").getRowsFiltered()).isEqualTo(2L);
    }

    @Test
    void unitesAnotherStreamsRecordsWithTheStreamsOwn() throws SQLException {
        Stream extra = PipelineRunHarness.stream("extra_items", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(text("code"), text("name")), null, null);
        Stream items = PipelineRunHarness.stepped(
                PipelineRunHarness.stream("all_items", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(text("code"), text("name")), null, null),
                union("extra_items"));

        PipelineRun run = h.willFetch("{\"code\":\"9\",\"name\":\"made\"}\n")
                .willFetch("{\"code\":\"1\",\"name\":\"one\"}\n")
                .run(PipelineRunHarness.definition(extra, items));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code || ':' || name FROM demo.all_items ORDER BY code")).containsExactly("1:one", "9:made");
    }

    @Test
    void takesTheNearestEarlierMatchOfARangeAndKeepsTheRowsWithNoMatch() throws SQLException {
        Stream holidays = PipelineRunHarness.stream("holidays", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(text("dt"), text("name")), null, null);
        Stream substitutes = PipelineRunHarness.stepped(
                PipelineRunHarness.stream("substitute_holidays", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(text("dt"), text("base_name")), null, null),
                join("holidays", JoinKind.LEFT,
                        "TO_DATE(other.dt, 'yyyy-MM-dd') < TO_DATE(this.dt, 'yyyy-MM-dd')"
                                + " AND TO_DATE(other.dt, 'yyyy-MM-dd') >= TO_DATE(this.dt, 'yyyy-MM-dd') - 7",
                        List.of(new NamedExpression("base_dt", "other.dt"), new NamedExpression("base_name", "other.name"))),
                latest(List.of("dt"), List.of(desc("base_dt"))));

        PipelineRun run = h.willFetch("{\"dt\":\"2020-09-28\",\"name\":\"far\"}\n{\"dt\":\"2020-10-01\",\"name\":\"chuseok\"}\n"
                        + "{\"dt\":\"2020-10-02\",\"name\":\"day after\"}\n")
                .willFetch("{\"dt\":\"2020-10-03\"}\n{\"dt\":\"2021-05-05\"}\n")
                .run(PipelineRunHarness.definition(holidays, substitutes));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT dt || ':' || COALESCE(base_name, '-') FROM demo.substitute_holidays ORDER BY dt"))
                .containsExactly("2020-10-03:day after", "2021-05-05:-");
    }

    @Test
    void aRecordAStepCannotEvaluateIsQuarantinedNamingTheStepAndTheRestLoad() throws SQLException {
        Stream sales = PipelineRunHarness.stepped(
                PipelineRunHarness.stream("sums", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(text("k"), Column.of("total", NeutralType.INTEGER, null, null, null, null, null)), null, null),
                group(List.of(new NamedExpression("k", "k")), List.of(new StepAggregate(StepFunction.SUM, "amt", "total"))));
        Stream tolerant = PipelineRunHarness.thresholds(sales, 5, 100.0);

        PipelineRun run = h.willFetch("{\"k\":\"a\",\"amt\":1}\n{\"k\":\"a\",\"amt\":\"n/a\"}\n{\"k\":\"a\",\"amt\":2}\n")
                .run(PipelineRunHarness.definition(PipelineRunHarness.stepped(tolerant, sales.recordSteps().toArray(new RecordStep[0]))));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT k || ':' || total FROM demo.sums")).containsExactly("a:3");
        assertThat(h.result(run, "sums").getRowsQuarantined()).isEqualTo(1L);
        assertThat(h.quarantined).hasSize(1);
        assertThat(h.quarantined.get(0).getReason()).contains("GROUP");
    }

    @Test
    void joinsOnAnyConditionNotOnlyAnEquality() throws SQLException {
        Stream ranges = PipelineRunHarness.stream("ranges", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(text("label"), text("lo"), text("hi")), null, null);
        Stream points = PipelineRunHarness.stepped(
                PipelineRunHarness.stream("points", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(text("p"), text("label")), null, null),
                join("ranges", JoinKind.LEFT, "this.p >= other.lo AND this.p < other.hi",
                        List.of(new NamedExpression("label", "other.label"))));

        PipelineRun run = h.willFetch("{\"label\":\"low\",\"lo\":0,\"hi\":10}\n{\"label\":\"high\",\"lo\":10,\"hi\":20}\n")
                .willFetch("{\"p\":5}\n{\"p\":10}\n{\"p\":99}\n")
                .run(PipelineRunHarness.definition(ranges, points));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT p || ':' || COALESCE(label, '-') FROM demo.points ORDER BY p"))
                .containsExactly("10:high", "5:low", "99:-");
    }
}
