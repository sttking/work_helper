package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Paging;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseAction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseRule;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 실행의 부름 상한에 닿은 실행은 실패가 아니라 BUDGET_STOPPED 로 끝나 받은 조각을 원본에 남기고 대상은 그대로 둔다.
 * 다음 실행은 같은 요청의 조각을 — 레코드 없이 끝난 조각도 — 다시 부르지 않고 앞 원본에서 이어 받으며, 모든 조각이 모이면
 * 한 번에 싣는다. 실은 조각은 다시 쓰지 않되 다른 요청의 조각은 남고, 끝까지 받지 못한 원본은 replay 하지 않는다.
 * Rule: DP-I28
 */
class PipelineCallBudgetResumeTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("indicator", NeutralType.TEXT, 20, null, null, PipelineDefinition.SLICE_VALUE, null),
            Column.of("code", NeutralType.TEXT, 20, null, null, null, null));

    /** 값마다 레코드 하나를, NONE 으로 시작하는 값에는 "없음" 코드를, PAGED 로 시작하는 값에는 두 쪽에 나눠 레코드 셋을 주는 원천 — 부른 값을 차례로 남긴다. */
    static final class Api extends EgressHttpClient {
        final List<String> calls = new CopyOnWriteArrayList<>();

        Api() {
            super(1000);
        }

        @Override
        public HttpResponse<byte[]> sendBytes(EgressTarget target, String method, String url, byte[] body,
                                              Map<String, String> headers, long readTimeoutMs) throws IOException {
            String value = url.substring(url.indexOf("ind=") + 4).split("&")[0];
            calls.add(value);
            if (value.startsWith("NONE")) {
                return HttpSourceRetryTest.response(200, "{\"code\":\"NODATA\"}", "application/json");
            }
            if (value.startsWith("PAGED")) {
                return HttpSourceRetryTest.response(200, url.contains("page=1")
                        ? "{\"data\":{\"items\":[{\"code\":\"1\"},{\"code\":\"2\"}]}}"
                        : "{\"data\":{\"items\":[{\"code\":\"3\"}]}}", "application/json");
            }
            return HttpSourceRetryTest.response(200, "{\"items\":[{\"code\":\"c-" + value + "\"}]}", "application/json");
        }
    }

    private final Api api = new Api();
    private final PipelineRunHarness h = new PipelineRunHarness(api);

    PipelineCallBudgetResumeTest() throws SQLException {
        h.runner.setFetchParallelism(1);
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    private static PipelineDefinition definition(int budget, String... values) {
        return definition(budget, Map.of("ind", "${value}"), values);
    }

    private static PipelineDefinition definition(int budget, Map<String, String> query, String... values) {
        return definition(budget, query, null, values);
    }

    private static PipelineDefinition definition(int budget, Map<String, String> query, List<ResponseRule> rules,
                                                 String... values) {
        return definition(new HttpSource("GET", "https://api.example.com/items", query, null, null, KeyPlacement.NONE,
                null, null, "items", null, null, null, null, budget, rules, null), values);
    }

    private static PipelineDefinition paged(int budget, String recordsPath, String... values) {
        return definition(new HttpSource("GET", "https://api.example.com/items", Map.of("ind", "${value}"), null, null,
                KeyPlacement.NONE, null, null, recordsPath, new Paging(PagingKind.PAGE, "page", 1, null, 2, null, null),
                null, null, null, budget, null, null), values);
    }

    private static PipelineDefinition definition(HttpSource http, String... values) {
        return new PipelineDefinition(http, null, List.of(PipelineRunHarness.sliced(
                PipelineRunHarness.stream("wdi", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                new Slicing(SliceKind.VALUES, null, null, List.of(values)))));
    }

    @Test
    void aRunThatReachesItsBudgetStopsWithoutFailingKeepsTheRawAndLoadsNothing() {
        PipelineRun run = h.run(definition(2, "A", "B", "C"));

        assertThat(run.getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        assertThat(run.getFailureReason()).contains("wdi").contains("부름 상한");
        assertThat(api.calls).containsExactly("A", "B");
        assertThat(h.result(run, "wdi").getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        assertThat(h.result(run, "wdi").isRawComplete()).isFalse();
        assertThat(h.result(run, "wdi").getRawPages()).isEqualTo(2);
        assertThatThrownBy(() -> h.rows("SELECT COUNT(*) FROM demo.wdi")).isInstanceOf(SQLException.class);
    }

    @Test
    void theNextRunContinuesFromTheKeptSlicesAndLoadsOnceEveryOneIsIn() throws SQLException {
        h.run(definition(2, "A", "B", "C"));

        PipelineRun next = h.run(definition(2, "A", "B", "C"));

        assertThat(next.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(api.calls).containsExactly("A", "B", "C");
        assertThat(h.rows("SELECT indicator, code FROM demo.wdi ORDER BY indicator"))
                .containsExactly("A|c-A", "B|c-B", "C|c-C");
        assertThat(h.result(next, "wdi").isRawComplete()).isTrue();

        api.calls.clear();
        PipelineRun replay = h.replay(definition(2, "A", "B", "C"), next);
        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(api.calls).isEmpty();
    }

    @Test
    void aRunThatStopsAgainCarriesTheEarlierSlicesSoTheThirdRunNeedsOnlyTheRest() throws SQLException {
        h.run(definition(1, "A", "B", "C"));
        PipelineRun second = h.run(definition(1, "A", "B", "C"));
        assertThat(second.getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);

        PipelineRun third = h.run(definition(1, "A", "B", "C"));

        assertThat(third.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(api.calls).containsExactly("A", "B", "C");
        assertThat(h.rows("SELECT code FROM demo.wdi ORDER BY code")).containsExactly("c-A", "c-B", "c-C");
    }

    @ParameterizedTest
    @EnumSource(value = ResponseAction.class, names = {"EMPTY", "END"})
    void slicesThatEndedEmptyAreCarriedOverWithoutACallAndCounted(ResponseAction action) throws SQLException {
        PipelineDefinition def = definition(2, Map.of("ind", "${value}"),
                List.of(new ResponseRule("code", List.of("NODATA"), null, action, null)),
                "NONE1", "NONE2", "NONE3", "A", "B");
        assertThat(h.run(def).getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        PipelineRun second = h.run(def);
        assertThat(second.getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        assertThat(second.getSlicesEmpty()).isEqualTo(3);

        PipelineRun third = h.run(def);

        assertThat(third.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(api.calls).containsExactly("NONE1", "NONE2", "NONE3", "A", "B");
        assertThat(third.getSlicesEmpty()).isEqualTo(3);
        assertThat(h.rows("SELECT code FROM demo.wdi ORDER BY code")).containsExactly("c-A", "c-B");
    }

    @Test
    void afterTheLoadTheEarlierSlicesAreNotUsedAgain() {
        h.run(definition(2, "A", "B", "C"));
        h.run(definition(2, "A", "B", "C"));
        api.calls.clear();

        PipelineRun later = h.run(definition(2, "A", "B", "C"));

        assertThat(later.getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        assertThat(api.calls).containsExactly("A", "B");
    }

    @Test
    void aLoadOfAnotherRequestLeavesTheSlicesItDidNotLoad() {
        h.run(definition(2, "A", "B", "C", "D"));
        assertThat(h.run(definition(2, "A", "X")).getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        api.calls.clear();

        PipelineRun resumed = h.run(definition(3, "A", "B", "C", "D"));

        assertThat(resumed.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(api.calls).containsExactly("A", "C", "D");
    }

    @Test
    void aChangedRequestDoesNotTakeTheKeptSlices() {
        h.run(definition(2, "A", "B", "C"));
        api.calls.clear();

        PipelineRun changed = h.run(definition(2, Map.of("ind", "${value}", "fmt", "json"), "A", "B", "C"));

        assertThat(changed.getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        assertThat(api.calls).containsExactly("A", "B");
    }

    @Test
    void aCorrectedRecordsPathFetchesTheSlicesAgainToTheirLastPage() throws SQLException {
        // 'data' 는 객체라 한 건으로 세어 조각마다 첫 쪽에서 끝난다.
        PipelineRun stopped = h.run(paged(2, "data", "PAGED1", "PAGED2", "PAGED3"));
        assertThat(stopped.getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        assertThat(api.calls).containsExactly("PAGED1", "PAGED2");

        PipelineRun corrected = h.run(paged(10, "data.items", "PAGED1", "PAGED2", "PAGED3"));

        assertThat(corrected.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT indicator, code FROM demo.wdi ORDER BY indicator, code")).containsExactly(
                "PAGED1|1", "PAGED1|2", "PAGED1|3", "PAGED2|1", "PAGED2|2", "PAGED2|3", "PAGED3|1", "PAGED3|2", "PAGED3|3");
    }

    @Test
    void aRunStoppedAtItsBudgetCannotBeReplayed() {
        PipelineRun stopped = h.run(definition(2, "A", "B", "C"));

        PipelineRun replay = h.replay(definition(2, "A", "B", "C"), stopped);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(api.calls).hasSize(2);
    }

    @Test
    void slicesFetchedAtOnceStopAtTheBudgetAndTheNextRunFinishesTheRest() throws SQLException {
        h.runner.setFetchParallelism(4);

        PipelineRun first = h.run(definition(2, "A", "B", "C", "D"));
        assertThat(first.getState()).isEqualTo(PipelineRunState.BUDGET_STOPPED);
        assertThat(api.calls).hasSize(2);

        PipelineRun next = h.run(definition(2, "A", "B", "C", "D"));

        assertThat(next.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(api.calls).hasSize(4).containsExactlyInAnyOrder("A", "B", "C", "D");
        assertThat(h.rows("SELECT code FROM demo.wdi ORDER BY code")).containsExactly("c-A", "c-B", "c-C", "c-D");
    }
}
