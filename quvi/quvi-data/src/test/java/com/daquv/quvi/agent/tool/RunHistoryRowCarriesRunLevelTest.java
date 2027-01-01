package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — run 이력 조회의 행마다 실린 run 조건에는 모델·결과 비교 값·상한과 함께 그 run 이 돈 Effort Preset 이
 *          있다. 단계만 다른 두 run 의 정답률 차이가 같은 조건의 차이로 읽히면 안 된다.
 *
 * Rule: TI-C12, TI-I58
 */
@ExtendWith(MockitoExtension.class)
class RunHistoryRowCarriesRunLevelTest {

    private static final Long UNIVERSE = 7L;

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;

    @Test
    void rowConditions_carryTheRunLevelBesideTheModel() throws Exception {
        AgentState state = new AgentState();
        state.setUserId("u1");
        given(quviSettingService.universeIdOf(any())).willReturn(UNIVERSE);
        given(evalRunService.listRunSummaries(any(), any())).willReturn(List.of(
                summary(2L), summary(1L)));
        given(evalRunService.readRunConditions(any())).willReturn(Map.of(
                2L, condition("high"),
                1L, condition(null)));

        String response = new ReadEvalRunsHandler(evalRunService, quviSettingService)
                .execute(state, "listEvalRuns", Map.of());

        JsonNode runs = JsonMappers.DEFAULT.readTree(response).path("data").path("runs");
        JsonNode high = runs.get(0).path("conditions");
        assertThat(high.path("llmModelName").asText()).isEqualTo("model-a");
        assertThat(high.path("effortPreset").asText()).isEqualTo("high");
        // 단계 없이 돈 run 도 칸은 있다 — 빠진 칸은 "모름" 과 구분되지 않는다
        JsonNode none = runs.get(1).path("conditions");
        assertThat(none.has("effortPreset")).isTrue();
        assertThat(none.path("effortPreset").isNull()).isTrue();
    }

    private static EvalRunSummaryDto summary(Long id) {
        return EvalRunSummaryDto.builder().id(id).startedAt(LocalDateTime.now()).universeId(UNIVERSE)
                .status(EvalRunStatus.COMPLETED).totalCount(3).passCount(3).build();
    }

    private static EvalRunConditionDto condition(String effortPreset) {
        return EvalRunConditionDto.builder().llmModelName("model-a")
                .compare(Map.of("tolerance", 0.01)).limits(Map.of("globalMaxTotalToolCalls", 12))
                .effortPreset(effortPreset).build();
    }
}
