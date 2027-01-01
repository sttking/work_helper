package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — 케이스 결과·이력·실행 요약은 overallPassed 옆에 판정 다섯을 함께 싣고, Grain·Range·판정
 *          불가는 실패 칸에 세지 않고 제 칸에 센다. 관리 도구(ReadEvalStatus·ReadEvalRuns)도 그 소비자다 —
 *          둘로 접어 보이면 판정 축이 무효가 된다. Undecidable 는 사유 종류별로 번호를 나눠 들고 나간다. 시간·Trajectory
 *          축을 못 지난 결과는 Result 축과 상관없이 실패 칸이다.
 *
 * <p>2026-09-23 PoC 에서 34건 run 을 "15 통과 / 19 실패" 로 읽고 gold 를 다시 쓰자는 결론까지
 * 갔다 — 사유 문자열을 한 건씩 파싱하고서야 Undecidable 2 / FAIL 10 / 실행 실패 7 로 갈렸다.
 *
 * Rule: TI-C24, SE-C3, SE-I87, TI-C7, TI-C8, TI-C12, TI-I82
 */
@ExtendWith(MockitoExtension.class)
class TestToolsKeepEveryVerdictTest {

    private static final Long UNIVERSE = 7L;
    private static final Long RUN_ID = 9L;

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService evalRunComparisonService;

    private AgentState state;
    private EvalCaseVersionService cases;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("u1");
        given(quviSettingService.universeIdOf(any())).willReturn(UNIVERSE);
        cases = EvalCaseVersionFixtures.oneVersion(1L, List.of(
                EvalCase.builder().id(101).displayNo(1).build(),
                EvalCase.builder().id(102).displayNo(2).build(),
                EvalCase.builder().id(103).displayNo(3).build(),
                EvalCase.builder().id(104).displayNo(4).build(),
                EvalCase.builder().id(105).displayNo(5).build()));
    }

    private ReadEvalStatusHandler getTestStatus() {
        return new ReadEvalStatusHandler(evalRunService, quviSettingService, quviEvalCaseRepository, textStoreService,
                cases, evalExecutionService, evalRunComparisonService);
    }

    private void givenRun(int totalCount, List<EvalRunResultDto> results) {
        given(evalRunService.getRun(RUN_ID)).willReturn(EvalRun.builder()
                .id(RUN_ID).universeId(UNIVERSE).startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(totalCount).build());
        given(evalRunService.getRunSummary(RUN_ID)).willReturn(EvalRunSummaryDto.builder().id(RUN_ID).build());
        given(evalRunService.getRunResults(any(), any())).willReturn(results);
    }

    @Test
    void getTestStatus_countsGrainRangeAndUndecidableInTheirOwnBuckets_andSplitsUndecidableByKind() throws Exception {
        givenRun(5, List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true).resultVerdict(Verdict.PASS).build(),
                EvalRunResultDto.builder().evalCaseId(105).overallPassed(false).resultVerdict(Verdict.RANGE_WIDER)
                        .verdictDetail("biz_year").build(),
                EvalRunResultDto.builder().evalCaseId(102).overallPassed(false).resultVerdict(Verdict.FAIL)
                        .resultFailReasonText("행 수 불일치").build(),
                EvalRunResultDto.builder().evalCaseId(103).overallPassed(false).resultVerdict(Verdict.GRAIN_MISMATCH)
                        .verdictDetail("PRED_FINER").build(),
                EvalRunResultDto.builder().evalCaseId(104).overallPassed(false).resultVerdict(Verdict.UNDECIDABLE)
                        .verdictDetail("[SHAPE] gold 에 HAVING 이 있음(집계 후 필터) / [ADDITIVITY] 가산성 미선언: t.amt")
                        .normalizations(List.of("pred unpivoted by ym (3 columns → rows)"))
                        .goldSql("SELECT 1").predSql("SELECT 2")
                        .goldResultPreview(new ResultPreview(1, List.of("n"), List.<Object[]>of(new Object[]{1}), List.of())).build()));
        given(evalRunService.readRunConditions(any())).willReturn(Map.of());
        ReadEvalStatusHandler handler = getTestStatus();

        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus",
                Map.of("runId", RUN_ID, "evalCaseIds", List.of(4, 5), "withResultPreview", true))));

        JsonNode counts = data.path("counts");
        assertThat(counts.path("passed").asInt()).isEqualTo(1);
        assertThat(counts.path("failed").asInt()).isEqualTo(1);
        assertThat(counts.path("grain").asInt()).isEqualTo(1);
        assertThat(counts.path("range").asInt()).isEqualTo(1);
        assertThat(counts.path("undecidable").asInt()).isEqualTo(1);
        // 분모에는 다섯이 다 들고 분자에는 PASS 만 든다
        assertThat(data.path("successRate").asDouble()).isEqualTo(20.0);

        JsonNode cases = data.path("cases");
        assertThat(cases.path("failed")).extracting(JsonNode::asInt).containsExactly(2);
        assertThat(cases.path("grain")).extracting(JsonNode::asInt).containsExactly(3);
        assertThat(cases.path("range")).extracting(JsonNode::asInt).containsExactly(5);
        // 한 케이스가 두 종류에 들면 두 칸에 모두 있다 — 종류별 건수를 모델이 세지 않는다
        assertThat(cases.path("undecidable").path("SHAPE")).extracting(JsonNode::asInt).containsExactly(4);
        assertThat(cases.path("undecidable").path("ADDITIVITY")).extracting(JsonNode::asInt).containsExactly(4);

        assertThat(detail(data, 5).path("verdictDetail").asText()).isEqualTo("biz_year");
        JsonNode undecidable = detail(data, 4);
        assertThat(undecidable.path("status").asText()).isEqualTo("undecidable");
        assertThat(undecidable.path("verdict").asText()).isEqualTo("UNDECIDABLE");
        assertThat(undecidable.path("verdictKinds")).extracting(JsonNode::asText)
                .containsExactly("SHAPE", "ADDITIVITY");
        assertThat(undecidable.path("normalizations").get(0).asText()).contains("unpivoted");
        // 고른 케이스의 gold·pred — 느린 케이스도 EditEval 없이 대조한다
        assertThat(undecidable.path("goldSql").asText()).isEqualTo("SELECT 1");
        assertThat(undecidable.path("predSql").asText()).isEqualTo("SELECT 2");
        assertThat(undecidable.has("goldResult")).isTrue();
        // 케이스를 고르지 않은 조회에는 내용이 실리지 않는다
        JsonNode plain = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("runId", RUN_ID))));
        assertThat(plain.has("details")).isFalse();
    }

    @Test
    void getTestStatus_listsEveryNumberThatDidNotPass_inItsOwnBucket() throws Exception {
        givenRun(3, List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true).build(),
                EvalRunResultDto.builder().evalCaseId(102).overallPassed(false).resultVerdict(Verdict.UNDECIDABLE).build(),
                EvalRunResultDto.builder().evalCaseId(103).overallPassed(false).resultVerdict(Verdict.FAIL).build()));

        JsonNode data = data(getTestStatus().execute(state, "getTestStatus", Map.of("runId", RUN_ID)));

        // Undecidable 를 실패 칸에 넣거나 숨기면 "failed 0" 이나 "failed 2" 만 보고 끝난다
        assertThat(data.path("cases").path("failed")).extracting(JsonNode::asInt).containsExactly(3);
        assertThat(data.path("cases").path("undecidable").path(EvalResultShape.KIND_UNRECORDED))
                .extracting(JsonNode::asInt).containsExactly(2);
        assertThat(data.path("cases").path("passed")).extracting(JsonNode::asInt).containsExactly(1);
    }

    /** 시간·Trajectory 축을 못 지난 결과는 Result 축이 Grain·Undecidable 이어도 Fail 칸이다 — 화면 배지와 같은 규칙. */
    @Test
    void getTestStatus_countsATimeOrTrajectoryFailureAsFailed_whateverTheResultAxisSays() throws Exception {
        givenRun(2, List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(false).resultVerdict(Verdict.GRAIN_MISMATCH)
                        .timePassed(false).trajectoryPassed(true).build(),
                EvalRunResultDto.builder().evalCaseId(102).overallPassed(false).resultVerdict(Verdict.UNDECIDABLE)
                        .timePassed(true).trajectoryPassed(false).build()));

        JsonNode data = data(getTestStatus().execute(state, "getTestStatus", Map.of("runId", RUN_ID)));

        assertThat(data.path("cases").path("failed")).extracting(JsonNode::asInt).containsExactly(1, 2);
        assertThat(data.path("counts").path("grain").asInt()).isZero();
        assertThat(data.path("counts").path("undecidable").asInt()).isZero();
    }

    @Test
    void listEvalRuns_countsUndecidableOutsideFailed() throws Exception {
        ReadEvalRunsHandler handler = new ReadEvalRunsHandler(evalRunService, quviSettingService);
        given(evalRunService.listRunSummaries(any(), any())).willReturn(List.of(
                EvalRunSummaryDto.builder().id(RUN_ID).startedAt(LocalDateTime.now()).universeId(UNIVERSE)
                        .label("run-9").status(EvalRunStatus.COMPLETED)
                        .totalCount(5).passCount(1).failCount(1).grainMismatchCount(1).rangeWiderCount(1)
                        .undecidableCount(1)
                        .build()));
        given(evalRunService.readRunConditions(any())).willReturn(Map.of());

        JsonNode row = JsonMappers.DEFAULT.readTree(whenSuccess("listEvalRuns", handler.execute(state, "listEvalRuns", Map.of())))
                .path("data").path("runs").get(0);

        JsonNode counts = row.path("counts");
        assertThat(counts.path("failed").asInt()).isEqualTo(1);
        assertThat(counts.path("grain").asInt()).isEqualTo(1);
        assertThat(counts.path("range").asInt()).isEqualTo(1);
        assertThat(counts.path("undecidable").asInt()).isEqualTo(1);
        assertThat(counts.path("notJudged").asInt()).isZero();
        assertThat(row.path("successRate").asDouble()).isEqualTo(20.0);
    }

    private static JsonNode data(String response) throws Exception {
        JsonNode root = JsonMappers.DEFAULT.readTree(response);
        assertThat(root.path("success").asBoolean()).as(response).isTrue();
        return root.path("data");
    }

    private static JsonNode detail(JsonNode data, int displayNo) {
        for (JsonNode d : data.path("details")) {
            if (d.path("displayNo").asInt() == displayNo) return d;
        }
        throw new AssertionError("no detail " + displayNo + " in " + data.path("details"));
    }
}
