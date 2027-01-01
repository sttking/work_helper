package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.EvalCaseHistoryEntryDto;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto.Bucket;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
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
import java.util.stream.IntStream;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — 케이스별 판정 이력은 {@code withHistory} 를 켠 호출의 {@code evalCaseIds} 케이스에만, 오래된 것부터 실리고,
 *          켜지 않으면 응답에 이력이 없다. 이력 길이 때문에 {@code evalCaseIds} 없이, 또는 열 개를 넘겨서는 켤 수 없다.
 *
 * <p>상한이 무너지면 응답 크기가 케이스 수 × 이력 길이로 자라 상태 조회의 "부르는 쪽이 크기를 가늠한다" 가 깨진다.
 *
 * Rule: TI-C24
 */
@ExtendWith(MockitoExtension.class)
class GetTestStatusCarriesCaseHistoryTest {

    private static final Long UNIVERSE = 7L;
    private static final List<EvalCase> CASES = List.of(
            EvalCase.builder().id(101).versionId(5L).displayNo(1).build(),
            EvalCase.builder().id(102).versionId(5L).displayNo(2).build());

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
                EvalCaseVersionFixtures.oneVersion(5L, CASES), evalExecutionService, evalRunComparisonService);
        state = new AgentState();
        state.setUserId("u1");
        state.setVersionId(5L);
        given(quviSettingService.universeIdOf(any())).willReturn(UNIVERSE);
        lenient().when(quviEvalCaseRepository.findByVersionIdWithToolLimits(5L)).thenReturn(CASES);
        lenient().when(evalRunService.getLatestResultsPerTestWithBaseline(any(), any(), any())).thenReturn(List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true).runId(318L).origin("current").build(),
                EvalRunResultDto.builder().evalCaseId(102).overallPassed(true).runId(318L).origin("current").build()));
    }

    @Test
    void history_isCarriedOldestFirstOnlyForTheChosenCases_withTheStatusVocabularyOfTheBody() throws Exception {
        given(evalRunComparisonService.caseHistory(101, 12)).willReturn(List.of(
                entry(281L, Bucket.PASS), entry(290L, Bucket.FAIL), entry(304L, Bucket.PASS),
                entry(311L, Bucket.NOT_JUDGED), entry(318L, Bucket.GRAIN)));

        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus",
                Map.of("evalCaseIds", List.of(1), "withHistory", true))));

        JsonNode detail = data.path("details").get(0);
        assertThat(detail.path("displayNo").asInt()).isEqualTo(1);
        List<String> pairs = new ArrayList<>();
        detail.path("history").forEach(e -> pairs.add(e.path("runId").asLong() + ":" + e.path("status").asText()));
        assertThat(pairs).containsExactly("281:passed", "290:failed", "304:passed", "311:notJudged", "318:grain");
        assertThat(detail.has("flips")).isTrue();
        // 고르지 않은 케이스의 이력은 읽지도 싣지도 않는다
        verify(evalRunComparisonService, never()).caseHistory(102, 12);
    }

    @Test
    void history_isAbsentUnlessAsked() throws Exception {
        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseIds", List.of(1)))));

        assertThat(data.path("details").get(0).has("history")).isFalse();
        assertThat(data.path("details").get(0).has("flips")).isFalse();
        verify(evalRunComparisonService, never()).caseHistory(anyInt(), anyInt());
    }

    @Test
    void history_isRejectedWithoutEvalCaseIds() throws Exception {
        String result = whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("withHistory", true)));

        assertThat(result).contains("\"success\":false").contains("INVALID_ARGUMENT");
        verify(evalRunComparisonService, never()).caseHistory(anyInt(), anyInt());
    }

    @Test
    void history_isRejectedBeyondTheCaseCap() throws Exception {
        List<Integer> eleven = IntStream.rangeClosed(1, ReadEvalStatusHandler.MAX_HISTORY_CASES + 1)
                .boxed().toList();

        String result = whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseIds", eleven, "withHistory", true)));

        assertThat(result).contains("\"success\":false").contains("INVALID_ARGUMENT");
    }

    @Test
    void history_isCarriedForARunCoordinateToo() throws Exception {
        given(evalRunService.getRun(318L)).willReturn(EvalRun.builder()
                .id(318L).universeId(UNIVERSE).versionId(5L).startedAt(LocalDateTime.now())
                .status(EvalRunStatus.COMPLETED).totalCount(1).passCount(1).failCount(0).build());
        given(evalRunService.getRunSummary(318L)).willReturn(EvalRunSummaryDto.builder().id(318L).build());
        given(evalRunService.getRunResults(any(), any())).willReturn(List.of(
                EvalRunResultDto.builder().evalCaseId(101).overallPassed(true).build()));
        given(evalRunComparisonService.caseHistory(101, 12)).willReturn(List.of(entry(318L, Bucket.PASS)));

        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus",
                Map.of("runId", 318L, "evalCaseIds", List.of(1), "withHistory", true))));

        assertThat(data.path("details").get(0).path("history").get(0).path("runId").asLong()).isEqualTo(318L);
    }

    private static EvalCaseHistoryEntryDto entry(Long runId, Bucket bucket) {
        return EvalCaseHistoryEntryDto.builder().runId(runId).versionId(5L)
                .runStatus(EvalRunStatus.COMPLETED).bucket(bucket).build();
    }

    private static JsonNode data(String response) throws Exception {
        return JsonMappers.DEFAULT.readTree(response).path("data");
    }
}
