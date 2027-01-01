package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.dto.eval.TurnOutcome;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;

/**
 * Purpose: invariant — run 좌표를 지정한 상태 조회는 <b>그 run 의 결과만</b> 보인다. 그 run 이 다루지
 *          않은 케이스가 다른 run 의 최신 결과로 메워지지 않고, 그 run 이 판정하지 못한 케이스는
 *          "판정 없음"(notJudged)으로 남아 "한 번도 실행된 적 없음"(notRun)과 구분된다.
 *
 * <p>이 구분이 무너지면 두 run 을 견주는 계산에서 "안 돌렸다" 가 "통과했다" 로 접혀,
 * 부분 실행이 낀 비교가 <i>에러 없이</i> 틀린 회귀 목록을 낸다.
 *
 * Rule: TI-C24, TI-C7, TI-C8, TI-C11
 */
@ExtendWith(MockitoExtension.class)
class GetTestStatusRunCoordinateTest {

    private static final Long UNIVERSE = 7L;
    private static final Long RUN_ID = 9L;

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService evalRunComparisonService;

    private ReadEvalStatusHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new ReadEvalStatusHandler(
                evalRunService, quviSettingService, quviEvalCaseRepository, textStoreService,
                EvalCaseVersionFixtures.oneVersion(5L, THREE_CASES), evalExecutionService, evalRunComparisonService);
        state = new AgentState();
        state.setUserId("u1");
        state.setVersionId(5L);

        given(quviSettingService.universeIdOf(any())).willReturn(UNIVERSE);
    }

    private static final List<EvalCase> THREE_CASES = List.of(
            EvalCase.builder().id(101).versionId(5L).displayNo(1).build(),
            EvalCase.builder().id(102).versionId(5L).displayNo(2).build(),
            EvalCase.builder().id(103).versionId(5L).displayNo(3).build());

    private void givenThreeCasesInUniverse() {
        lenient().when(quviEvalCaseRepository.findByVersionIdWithToolLimits(5L)).thenReturn(THREE_CASES);
    }

    @Test
    void runCoordinate_showsOnlyThatRun_andKeepsNotJudgedDistinctFromNotRun() throws Exception {
        // given: run 9 는 케이스 3개를 대상으로 시작해 101 만 판정했고 102 는 미판정으로 끝났다.
        //        103 은 이 run 에 아예 없다 (다른 run 에는 결과가 있을 수 있다).
        givenThreeCasesInUniverse();
        given(evalRunService.getRun(RUN_ID)).willReturn(EvalRun.builder()
                .id(RUN_ID).universeId(UNIVERSE).versionId(5L).label("run-9")
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(3).passCount(1).failCount(0).build());
        given(evalRunService.getRunResults(any(), any())).willReturn(List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true).build(),
                EvalRunResultDto.builder().evalCaseId(102).overallPassed(null).build()));

        given(evalRunService.getRunSummary(RUN_ID)).willReturn(EvalRunSummaryDto.builder().id(RUN_ID).build());

        // when
        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("runId", RUN_ID))));

        // then: 모집단이 그 run 임을 응답이 스스로 밝힌다
        assertThat(data.path("scope").path("kind").asText()).isEqualTo("run");
        assertThat(data.path("scope").path("runId").asLong()).isEqualTo(RUN_ID);

        // 그 run 에 없는 103 은 최신 결과로 메워지지 않는다
        assertThat(numbers(data, "passed")).containsExactly(1);
        assertThat(numbers(data, "notJudged")).containsExactly(2);
        assertThat(data.path("cases").toString()).doesNotContain("3");

        // 좌표 조회에 "안 돌림" 은 없다 — 있으면 두 상태가 한 이름으로 접힌 것이다
        assertThat(data.path("cases").has("notRun")).isFalse();
        assertThat(data.path("counts").path("passed").asInt()).isEqualTo(1);
        assertThat(data.path("counts").path("failed").asInt()).isZero();
        // 결과 행조차 안 남은 1건(대상 3 - 결과 행 2)도 판정 없음이다 — run 이력이 세는 notJudged 와 같은 칸, 같은 수
        assertThat(data.path("counts").path("notJudged").asInt()).isEqualTo(2);
        assertThat(data.path("counts").has("notRecorded")).isFalse();
        // 번호가 없어 cases 에서 빠진 몫은 개수로 밝힌다
        assertThat(data.path("noResultRow").asInt()).isEqualTo(1);
        // 분모는 그 run 의 대상 수(3) — 미판정·미기록도 분모에 든다 (EditEval 와 같은 분모)
        assertThat(data.path("total").asInt()).isEqualTo(3);
        assertThat(data.path("successRate").asDouble()).isEqualTo(33.3);
    }

    @Test
    void runCoordinate_caseDeletedSince_stillCountsItsVerdict_soTheRateMatchesTheRunHistory() throws Exception {
        // given: run 9 는 케이스 3개를 판정해 둘이 통과했다. 그 중 통과한 199 는 그 뒤 이 대화의 Version 에서 지워졌다.
        givenThreeCasesInUniverse();
        given(evalRunService.getRun(RUN_ID)).willReturn(EvalRun.builder()
                .id(RUN_ID).universeId(UNIVERSE).versionId(5L).label("run-9")
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(3).passCount(2).failCount(1).build());
        given(evalRunService.getRunResults(any(), any())).willReturn(List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true).build(),
                EvalRunResultDto.builder().evalCaseId(102).overallPassed(false).build(),
                EvalRunResultDto.builder().evalCaseId(199).overallPassed(true).build()));
        given(evalRunService.getRunSummary(RUN_ID)).willReturn(EvalRunSummaryDto.builder().id(RUN_ID).build());

        // when
        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("runId", RUN_ID))));

        // then: 건수·정답률은 그 run 이 남긴 판정 전부다 — run 이력의 2/3 과 같다
        assertThat(data.path("counts").path("passed").asInt()).isEqualTo(2);
        assertThat(data.path("counts").path("failed").asInt()).isEqualTo(1);
        assertThat(data.path("total").asInt()).isEqualTo(3);
        assertThat(data.path("successRate").asDouble()).isEqualTo(66.7);
        // 지금 번호가 없는 케이스는 cases 에만 빠지고, 그 몫이 개수로 밝혀진다
        assertThat(numbers(data, "passed")).containsExactly(1);
        assertThat(data.path("deleted").asInt()).isEqualTo(1);
        assertThat(data.path("counts").path("notJudged").asInt()).isZero();
        assertThat(data.has("noResultRow")).isFalse();
    }

    @Test
    void runCoordinate_multiTurnCase_pairsTheRecordedQuestionWithTheSameTurnsGold() throws Exception {
        // given: 멀티턴 케이스 101 의 결과 — 기록된 질문은 turn-0 것, top-level gold 는 마지막 턴 것이다
        givenThreeCasesInUniverse();
        given(evalRunService.getRun(RUN_ID)).willReturn(EvalRun.builder()
                .id(RUN_ID).universeId(UNIVERSE).versionId(5L).label("run-9")
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(1).passCount(1).failCount(0).build());
        given(evalRunService.getRunResults(any(), any())).willReturn(List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true)
                        .inputQuestion("지점별 예금 잔액").goldSql("SELECT B FROM T WHERE B = '강남점'")
                        .turnResults(List.of(
                                TurnOutcome.builder().turnIndex(0).question("지점별 예금 잔액")
                                        .goldSql("SELECT B, SUM(A) FROM T GROUP BY B").build(),
                                TurnOutcome.builder().turnIndex(1).question("그 중 강남점만")
                                        .goldSql("SELECT B FROM T WHERE B = '강남점'").build()))
                        .build()));
        given(evalRunService.getRunSummary(RUN_ID)).willReturn(EvalRunSummaryDto.builder().id(RUN_ID).build());

        // when
        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("runId", RUN_ID, "evalCaseIds", List.of(1)))));

        // then: turn-0 질문 곁에 마지막 턴 gold 가 놓이면 케이스의 질문·gold 로 읽힌다
        JsonNode detail = data.path("details").get(0);
        assertThat(detail.path("question").asText()).isEqualTo("지점별 예금 잔액");
        assertThat(detail.path("goldSql").asText()).isEqualTo("SELECT B, SUM(A) FROM T GROUP BY B");
    }

    @Test
    void runCoordinate_rejectsRunFromAnotherUniverse() throws Exception {
        // given: 다른 범위의 run 좌표
        given(evalRunService.getRun(RUN_ID)).willReturn(EvalRun.builder()
                .id(RUN_ID).universeId(UNIVERSE + 1).startedAt(LocalDateTime.now())
                .totalCount(1).passCount(0).failCount(0).status(EvalRunStatus.COMPLETED).build());

        // when
        String result = whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("runId", RUN_ID)));

        // then: 남의 범위 실행을 이 범위의 숫자로 보여주지 않는다
        assertThat(result).contains("\"success\":false").contains("INVALID_ARGUMENT");
    }

    private static JsonNode data(String response) throws Exception {
        return JsonMappers.DEFAULT.readTree(response).path("data");
    }

    private static List<Integer> numbers(JsonNode data, String status) {
        List<Integer> out = new ArrayList<>();
        data.path("cases").path(status).forEach(n -> out.add(n.asInt()));
        return out;
    }
}
