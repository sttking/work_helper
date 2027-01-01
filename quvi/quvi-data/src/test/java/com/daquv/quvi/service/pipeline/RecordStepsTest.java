package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.JoinKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NamedExpression;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepAggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepFunction;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.asc;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.desc;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.group;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.join;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.keepKeysWhere;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.latest;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.number;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a step's result depends on the records and their order only: two records equal under an order keep the
 * order they came in, a null sorts last whichever way it is ordered, records with a null key are one key, a null never
 * equals a null in a join, a join gives the same records whether the equality in its condition finds the matches
 * through an index or the condition is tried on every pair, a record a join quarantines leaves none of its matches, and
 * an aggregate is over the values that are not null.
 * Rule: DP-I31
 */
class RecordStepsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static List<StepRow> rows(String... json) {
        List<StepRow> out = new ArrayList<>();
        try {
            for (String j : json) out.add(new StepRow(JSON.readTree(j), Map.of(), 1, out.size() + 1));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return out;
    }

    private static List<String> texts(RecordSteps.Outcome o) {
        return o.rows().stream().map(r -> r.node().toString()).toList();
    }

    private static RecordSteps.Outcome run(List<StepRow> in, List<StepRow> other, RecordStep... steps) {
        return new RecordSteps(List.of(steps), false, false, 1000).apply(in, t -> other);
    }

    @Test
    void twoRecordsEqualUnderTheOrderKeepTheOrderTheyCameIn() {
        List<StepRow> in = rows("{\"k\":1,\"v\":5,\"id\":\"first\"}", "{\"k\":1,\"v\":5,\"id\":\"second\"}",
                "{\"k\":1,\"v\":9,\"id\":\"third\"}");

        assertThat(texts(run(in, null, latest(List.of("k"), List.of(asc("v")))))).containsExactly(
                "{\"k\":1,\"v\":5,\"id\":\"first\"}");
        assertThat(texts(run(in, null, number(List.of("k"), List.of(asc("v")), "n")))).containsExactly(
                "{\"k\":1,\"v\":5,\"id\":\"first\",\"n\":1}", "{\"k\":1,\"v\":5,\"id\":\"second\",\"n\":2}",
                "{\"k\":1,\"v\":9,\"id\":\"third\",\"n\":3}");
    }

    @Test
    void aNullSortsLastWhicheverWayItIsOrderedAndNullKeysAreOneKey() {
        List<StepRow> in = rows("{\"k\":null,\"v\":null,\"id\":\"a\"}", "{\"k\":null,\"v\":3,\"id\":\"b\"}",
                "{\"id\":\"c\",\"v\":4}");

        assertThat(texts(run(in, null, latest(List.of("k"), List.of(asc("v")))))).containsExactly(
                "{\"k\":null,\"v\":3,\"id\":\"b\"}");
        assertThat(texts(run(in, null, latest(List.of("k"), List.of(desc("v")))))).containsExactly(
                "{\"id\":\"c\",\"v\":4}");
    }

    @Test
    void aJoinGivesTheSameRecordsThroughTheIndexAndTheConditionOnEveryPair() {
        List<StepRow> in = rows("{\"a\":1}", "{\"a\":\"2\"}", "{\"a\":null}", "{\"a\":3}");
        List<StepRow> other = rows("{\"b\":\"1.0\",\"x\":\"p\"}", "{\"b\":2,\"x\":\"q\"}", "{\"b\":null,\"x\":\"r\"}",
                "{\"b\":2,\"x\":\"s\"}");
        List<NamedExpression> fields = List.of(new NamedExpression("x", "other.x"));

        RecordSteps.Outcome indexed = run(in, other, join("o", JoinKind.LEFT, "this.a = other.b", fields));
        // 같음이 항 앞에 괄호로 묶이면 짝 후보를 줄이지 못해 모든 짝에 조건을 건다.
        RecordSteps.Outcome everyPair = run(in, other, join("o", JoinKind.LEFT, "(this.a = other.b OR 1 = 0)", fields));

        assertThat(texts(indexed)).containsExactlyElementsOf(texts(everyPair));
        assertThat(texts(indexed)).containsExactly("{\"a\":1,\"x\":\"p\"}", "{\"a\":\"2\",\"x\":\"q\"}",
                "{\"a\":\"2\",\"x\":\"s\"}", "{\"a\":null,\"x\":null}", "{\"a\":3,\"x\":null}");
    }

    @Test
    void aRecordAJoinCannotEvaluateOnOneMatchIsQuarantinedOnceWithNoneOfItsMatches() {
        List<StepRow> in = rows("{\"k\":1}", "{\"k\":2}");
        List<StepRow> other = rows("{\"k\":1,\"amt\":\"5\"}", "{\"k\":1,\"amt\":\"n/a\"}", "{\"k\":2,\"amt\":\"7\"}");
        List<NamedExpression> fields = List.of(new NamedExpression("amt", "CAST(other.amt AS INTEGER)"));

        for (JoinKind kind : List.of(JoinKind.INNER, JoinKind.LEFT)) {
            RecordSteps.Outcome out = run(in, other, join("o", kind, "this.k = other.k", fields));

            assertThat(texts(out)).containsExactly("{\"k\":2,\"amt\":7}");
            assertThat(out.bad()).hasSize(1);
            assertThat(out.bad().get(0).row()).isSameAs(in.get(0));
            assertThat(out.bad().get(0).step()).contains("JOIN");
            assertThat(out.leftOut()).isZero();
        }
    }

    @Test
    void anInnerJoinCountsTheRecordsWithNoMatchAndAnAggregateIsOverTheValuesThatAreNotNull() {
        List<StepRow> in = rows("{\"k\":\"a\",\"v\":2}", "{\"k\":\"a\",\"v\":null}", "{\"k\":\"a\",\"v\":4}", "{\"k\":\"b\"}");

        RecordSteps.Outcome joined = run(in, rows("{\"k\":\"a\"}"), join("o", JoinKind.INNER, "this.k = other.k", null));
        RecordSteps.Outcome grouped = run(in, null, group(List.of(new NamedExpression("k", "k")), List.of(
                new StepAggregate(StepFunction.COUNT, null, "rows"), new StepAggregate(StepFunction.COUNT, "v", "vals"),
                new StepAggregate(StepFunction.SUM, "v", "sum"), new StepAggregate(StepFunction.AVG, "v", "avg"),
                new StepAggregate(StepFunction.MIN, "v", "min"), new StepAggregate(StepFunction.MAX, "v", "max"))));

        assertThat(joined.rows()).hasSize(3);
        assertThat(joined.leftOut()).isEqualTo(1L);
        JsonNode a = grouped.rows().get(0).node();
        assertThat(a.get("rows").decimalValue()).isEqualByComparingTo("3");
        assertThat(a.get("vals").decimalValue()).isEqualByComparingTo("2");
        assertThat(a.get("sum").decimalValue()).isEqualByComparingTo("6");
        assertThat(a.get("avg").decimalValue()).isEqualByComparingTo("3");
        assertThat(a.get("min").decimalValue()).isEqualByComparingTo("2");
        assertThat(a.get("max").decimalValue()).isEqualByComparingTo("4");
        JsonNode b = grouped.rows().get(1).node();
        assertThat(b.get("sum").isNull()).isTrue();
        assertThat(b.get("rows").decimalValue()).isEqualByComparingTo("1");
    }

    @Test
    void aGroupWhoseNewestRecordCannotBeJudgedIsLeftOutAndThatRecordIsQuarantined() {
        List<StepRow> in = rows("{\"k\":1,\"v\":9,\"s\":{\"x\":1}}", "{\"k\":1,\"v\":1,\"s\":\"ok\"}", "{\"k\":2,\"v\":1,\"s\":\"ok\"}");

        RecordSteps.Outcome out = run(in, null, keepKeysWhere(List.of("k"), List.of(desc("v")), "s = 'ok'"));

        assertThat(texts(out)).containsExactly("{\"k\":2,\"v\":1,\"s\":\"ok\"}");
        assertThat(out.bad()).hasSize(1);
        assertThat(out.bad().get(0).step()).contains("KEEP_KEYS_WHERE");
        assertThat(out.leftOut()).isEqualTo(1L);
    }
}
