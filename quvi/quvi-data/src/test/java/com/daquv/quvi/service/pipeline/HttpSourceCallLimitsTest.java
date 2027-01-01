package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Paging;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseAction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseRule;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * property — 창 속도 제한은 어느 창에서도 한도를 넘는 부름을 내보내지 않고, 최소 간격과 함께 걸리며, 다시 부르기도 한 번으로 센다.
 * 실행의 부름 상한은 다시 부르기까지 센 부름이 상한을 넘으면 더 부르지 않고 멈춘다.
 * Rule: DP-I8
 */
class HttpSourceCallLimitsTest {

    private static final RunVariables VARS = new RunVariables(LocalDate.of(2026, 12, 12), null);

    @Test
    void aWindowHoldsTheCallBeyondItsLimitUntilTheOldestLeavesTheWindow() {
        long[] now = {0};
        CallPacer pacer = new CallPacer(() -> now[0]);

        List<Long> waits = new ArrayList<>();
        for (int i = 0; i < 7; i++) waits.add(pacer.reserve(0, 3, 10_000));

        // 3 번까지는 바로, 그 뒤는 열 초 앞 세 번이 창을 비운 만큼씩 미룬다.
        assertThat(waits).containsExactly(0L, 0L, 0L, 10_000L, 10_000L, 10_000L, 20_000L);
    }

    @Test
    void aWindowAndAMinimumIntervalHoldTogether() {
        long[] now = {0};
        CallPacer pacer = new CallPacer(() -> now[0]);

        List<Long> waits = new ArrayList<>();
        for (int i = 0; i < 3; i++) waits.add(pacer.reserve(1_000, 2, 10_000));

        assertThat(waits).containsExactly(0L, 1_000L, 10_000L);
    }

    @Test
    void aCallAfterTheWindowPassedGoesAtOnce() {
        long[] now = {0};
        CallPacer pacer = new CallPacer(() -> now[0]);
        pacer.reserve(0, 1, 5_000);
        now[0] = 5_000;

        assertThat(pacer.reserve(0, 1, 5_000)).isZero();
    }

    @Test
    void aRetryTakesAPlaceInTheWindowToo() {
        HttpSourceRetryTest.ScriptedEgress egress = new HttpSourceRetryTest.ScriptedEgress();
        egress.script.add(new Object[]{503, "busy"});
        egress.script.add(new Object[]{200, "{\"items\":[]}"});
        List<Long> slept = new ArrayList<>();
        HttpSourceFetcher fetcher = new HttpSourceFetcher(egress, new ObjectMapper(), slept::add, 10, 1000, 1,
                new CallPacer(() -> 0L));

        fetcher.fetch(source(5, 1, null), "k", VARS, (page, body) -> { }, null);

        assertThat(egress.urls).hasSize(2);
        assertThat(slept).contains(5_000L);
    }

    @Test
    void theBudgetStopsTheRunBeforeTheCallBeyondItAndCountsRetries() {
        HttpSourceRetryTest.ScriptedEgress egress = new HttpSourceRetryTest.ScriptedEgress();
        egress.script.add(new Object[]{503, "busy"});
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":1}]}"});
        HttpSourceFetcher fetcher = new HttpSourceFetcher(egress, new ObjectMapper(), ms -> { }, 10, 1000, 1);
        CallBudget budget = new CallBudget(2);

        fetcher.fetch(source(null, null, null), "k", VARS, (page, body) -> { }, budget);

        assertThat(budget.used()).isEqualTo(2);
        assertThatThrownBy(() -> fetcher.fetch(source(null, null, null), "k", VARS, (page, body) -> { }, budget))
                .isInstanceOf(CallBudgetReached.class);
        assertThat(egress.urls).hasSize(2);
    }

    @Test
    void aBudgetThatRunsOutBetweenPagesKeepsThePagesAlreadyGiven() {
        HttpSourceRetryTest.ScriptedEgress egress = new HttpSourceRetryTest.ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":1}]}"});
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":2}]}"});
        HttpSourceFetcher fetcher = new HttpSourceFetcher(egress, new ObjectMapper(), ms -> { }, 10, 1000, 1);
        List<Integer> pages = new ArrayList<>();
        HttpSource paged = new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.NONE,
                null, null, "items", new Paging(PagingKind.PAGE, "page", 1, null, 1, null, null), null);

        assertThatThrownBy(() -> fetcher.fetch(paged, null, VARS, (page, body) -> pages.add(page), new CallBudget(2)))
                .isInstanceOf(CallBudgetReached.class);

        assertThat(pages).containsExactly(1, 2);
    }

    @Test
    void theSliceKeyIsTheSameForTheSameRequestAndDiffersWhenTheRequestDiffers() {
        HttpSource a = new HttpSource("GET", "https://api.example.com/items", Map.of("v", "${value}"), null, null,
                KeyPlacement.QUERY, "serviceKey", null, "items", null, null);
        HttpSource b = new HttpSource("GET", "https://api.example.com/items", Map.of("v", "${value}", "x", "1"), null,
                null, KeyPlacement.QUERY, "serviceKey", null, "items", null, null);

        assertThat(HttpSourceFetcher.sliceKey(a, VARS.withValue("A"))).isEqualTo(HttpSourceFetcher.sliceKey(a, VARS.withValue("A")))
                .isNotEqualTo(HttpSourceFetcher.sliceKey(a, VARS.withValue("B")))
                .isNotEqualTo(HttpSourceFetcher.sliceKey(b, VARS.withValue("A")));
    }

    @Test
    void theSliceKeyChangesWithTheResponseFormatAndTheResponseRulesButNotWhenTheyAreEmpty() {
        HttpSource plain = new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.NONE,
                null, null, "items", null, null);
        HttpSource csv = new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.NONE,
                null, null, "items", null, null,
                new RecordFormat(FormatKind.CSV, ";", null, null, null, null, null));
        HttpSource csvOtherDelimiter = new HttpSource("GET", "https://api.example.com/items", null, null, null,
                KeyPlacement.NONE, null, null, "items", null, null,
                new RecordFormat(FormatKind.CSV, ",", null, null, null, null, null));
        HttpSource jsonFormat = new HttpSource("GET", "https://api.example.com/items", null, null, null,
                KeyPlacement.NONE, null, null, "items", null, null,
                new RecordFormat(FormatKind.JSON, null, null, null, null, null, null));
        HttpSource ruled = new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.NONE,
                null, null, "items", null, null,
                List.of(new ResponseRule("code", List.of("NODATA"), null, ResponseAction.EMPTY, null)));
        HttpSource noRules = new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.NONE,
                null, null, "items", null, null, List.<ResponseRule>of());

        assertThat(HttpSourceFetcher.sliceKey(csv, VARS)).isNotEqualTo(HttpSourceFetcher.sliceKey(plain, VARS))
                .isNotEqualTo(HttpSourceFetcher.sliceKey(csvOtherDelimiter, VARS));
        assertThat(HttpSourceFetcher.sliceKey(ruled, VARS)).isNotEqualTo(HttpSourceFetcher.sliceKey(plain, VARS));
        assertThat(HttpSourceFetcher.sliceKey(jsonFormat, VARS)).isEqualTo(HttpSourceFetcher.sliceKey(plain, VARS));
        assertThat(HttpSourceFetcher.sliceKey(noRules, VARS)).isEqualTo(HttpSourceFetcher.sliceKey(plain, VARS));
    }

    private static HttpSource source(Integer windowSeconds, Integer windowCalls, Integer budget) {
        return new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.QUERY, "serviceKey",
                null, "items", null, null, windowSeconds, windowCalls, budget);
    }
}
