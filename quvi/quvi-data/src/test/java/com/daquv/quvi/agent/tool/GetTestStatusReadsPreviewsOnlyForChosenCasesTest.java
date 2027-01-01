package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.eval.EvalRunService.ResultLoad;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;

/**
 * Purpose: property — runId 없는 상태 조회는 Branch 의 케이스 수와 무관하게 결과 행 미리보기를 evalCaseIds 로 고른 케이스
 *          것만 읽는다. 모집단은 판정·출처만 쓰므로 결과 행을 읽지 않는다 — 읽으면 상태 조회 한 번이 Branch 케이스
 *          수만큼 text_store 를 읽는다.
 */
@ExtendWith(MockitoExtension.class)
class GetTestStatusReadsPreviewsOnlyForChosenCasesTest {

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService evalRunComparisonService;

    private final List<Long> previewReads = new ArrayList<>();
    private ReadEvalStatusHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        List<EvalCase> cases = List.of(
                EvalCase.builder().id(101).versionId(1L).displayNo(1).build(),
                EvalCase.builder().id(102).versionId(1L).displayNo(2).build(),
                EvalCase.builder().id(103).versionId(1L).displayNo(3).build());
        handler = new ReadEvalStatusHandler(evalRunService, quviSettingService, quviEvalCaseRepository,
                textStoreService, EvalCaseVersionFixtures.oneVersion(1L, cases),
                evalExecutionService, evalRunComparisonService);
        state = new AgentState();
        state.setUserId("u1");
        given(quviSettingService.universeIdOf(any())).willReturn(7L);
        given(quviEvalCaseRepository.findByVersionIdWithToolLimits(1L)).willReturn(cases);
        // 모집단을 결과 행까지 읽으려 하면 이 stub 에 걸리지 않는다
        given(evalRunService.getLatestResultsPerTestWithBaseline(any(), any(), eq(ResultLoad.NONE))).willReturn(List.of(
                EvalRunResultDto.builder().id(1001L).evalCaseId(101).runId(10L).overallPassed(true)
                        .origin("current").build(),
                EvalRunResultDto.builder().id(1002L).evalCaseId(102).runId(10L).overallPassed(false)
                        .origin("current").build(),
                EvalRunResultDto.builder().id(1003L).evalCaseId(103).runId(10L).overallPassed(false)
                        .origin("current").build()));
        lenient().when(evalRunService.getResultsByIds(any(), eq(ResultLoad.PREVIEW))).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            previewReads.addAll(ids);
            return ids.stream().map(id -> EvalRunResultDto.builder().id(id).runId(10L).overallPassed(false)
                    .goldResultPreview(new ResultPreview(42, List.of("n"), List.of(), List.of()))
                    .predResultPreview(new ResultPreview(7, List.of("n"), List.of(), List.of()))
                    .build()).toList();
        });
    }

    @Test
    void statusWithoutEvalCaseIds_readsNoPreview() throws Exception {
        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of())));

        assertThat(data.path("cases").path("failed")).extracting(JsonNode::asInt).containsExactly(2, 3);
        assertThat(previewReads).isEmpty();
    }

    @Test
    void chosenCase_readsOnlyItsOwnPreview_andKeepsTheSourceOfThePopulation() throws Exception {
        JsonNode data = data(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of("evalCaseIds", List.of(2)))));

        assertThat(previewReads).containsExactly(1002L);
        JsonNode detail = data.path("details").get(0);
        assertThat(detail.path("goldRows").asInt()).isEqualTo(42);
        assertThat(detail.path("predRows").asInt()).isEqualTo(7);
        assertThat(detail.path("source").path("kind").asText()).isEqualTo("latestRun");
    }

    private static JsonNode data(String response) throws Exception {
        JsonNode root = JsonMappers.DEFAULT.readTree(response);
        assertThat(root.path("success").asBoolean()).as(response).isTrue();
        return root.path("data");
    }
}
