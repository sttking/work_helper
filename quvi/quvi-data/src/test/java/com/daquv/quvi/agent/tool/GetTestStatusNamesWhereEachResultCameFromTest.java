package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — 최신 결과는 번호마다 출처를 밝힌다: 이 Branch 의 가장 최근 run, 이 Branch 의 그 전 run, 조상 Branch 에서
 *          빌려 온 결과(그 Branch 이름과 함께). "가장 최근 run" 은 이 Branch 의 결과만으로 정한다 — 조상 Branch 에서 더 늦게 돈
 *          run 이 끼면 이 Branch 의 최신 결과가 지난 것으로 읽힌다.
 *
 * Rule: TI-C7, TI-C9, TI-I25
 */
@ExtendWith(MockitoExtension.class)
class GetTestStatusNamesWhereEachResultCameFromTest {

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;
    @Mock private EvalCaseRepository quviEvalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService evalRunComparisonService;

    @Test
    void latestRunIsThisBranchNewest_evenWhenTheAncestorRanLater() throws Exception {
        List<EvalCase> cases = List.of(
                EvalCase.builder().id(101).versionId(1L).displayNo(1).build(),
                EvalCase.builder().id(102).versionId(1L).displayNo(2).build(),
                EvalCase.builder().id(103).versionId(1L).displayNo(3).build(),
                EvalCase.builder().id(104).versionId(1L).displayNo(4).build());
        ReadEvalStatusHandler handler = new ReadEvalStatusHandler(evalRunService, quviSettingService,
                quviEvalCaseRepository, textStoreService, EvalCaseVersionFixtures.oneVersion(1L, cases),
                evalExecutionService, evalRunComparisonService);
        AgentState state = new AgentState();
        state.setUserId("u1");
        given(quviSettingService.universeIdOf(any())).willReturn(7L);
        given(quviEvalCaseRepository.findByVersionIdWithToolLimits(1L)).willReturn(cases);
        // 1 은 이 Branch 의 run 10, 2 는 이 Branch 의 run 8, 3 은 main 의 run 12(이 Branch 의 어느 run 보다 늦다), 4 는 안 돌림
        given(evalRunService.getLatestResultsPerTestWithBaseline(any(), any(), any())).willReturn(List.of(
                EvalRunResultDto.builder().evalCaseId(101).runId(10L).overallPassed(true).origin("current").build(),
                EvalRunResultDto.builder().evalCaseId(102).runId(8L).overallPassed(true).origin("current").build(),
                EvalRunResultDto.builder().evalCaseId(103).runId(12L).overallPassed(true).origin("baseline")
                        .originBranch("main").build()));

        JsonNode sources = JsonMappers.DEFAULT.readTree(whenSuccess("getTestStatus", handler.execute(state, "getTestStatus", Map.of())))
                .path("data").path("sources");

        assertThat(sources.path("latestRun").path("runId").asLong()).isEqualTo(10L);
        assertThat(sources.path("latestRun").path("displayNos")).extracting(JsonNode::asInt).containsExactly(1);
        assertThat(sources.path("earlierRun").get(0).path("runId").asLong()).isEqualTo(8L);
        assertThat(sources.path("earlierRun").get(0).path("displayNos")).extracting(JsonNode::asInt).containsExactly(2);
        assertThat(sources.path("inherited").get(0).path("branch").asText()).isEqualTo("main");
        assertThat(sources.path("inherited").get(0).path("displayNos")).extracting(JsonNode::asInt).containsExactly(3);
    }
}
