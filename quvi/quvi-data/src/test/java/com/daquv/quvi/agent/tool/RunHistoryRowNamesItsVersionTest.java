package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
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
 * Purpose: invariant — run 이력 조회의 행마다 그 run 이 돈 Version 이 Branch 와 그 안의 순번으로 실린다. main 은 commit 마다
 *          새 Version 이라, 둘 다 "main" 인 두 run 이 서로 다른 main 에서 돌았는지 행만 보고 가를 수 있어야 한다.
 *
 * Rule: TI-C12
 */
@ExtendWith(MockitoExtension.class)
class RunHistoryRowNamesItsVersionTest {

    private static final Long UNIVERSE = 7L;

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService quviSettingService;

    @Test
    void twoMainRows_carryTheirOwnVersionNumber() throws Exception {
        AgentState state = new AgentState();
        state.setUserId("u1");
        given(quviSettingService.universeIdOf(any())).willReturn(UNIVERSE);
        given(evalRunService.listRunSummaries(any(), any())).willReturn(List.of(
                summary(3L, 12), summary(2L, 11), summary(1L, null)));
        given(evalRunService.readRunConditions(any())).willReturn(Map.of());

        String response = new ReadEvalRunsHandler(evalRunService, quviSettingService)
                .execute(state, "listEvalRuns", Map.of());

        JsonNode runs = JsonMappers.DEFAULT.readTree(response).path("data").path("runs");
        assertThat(runs.get(0).path("branch").asText()).isEqualTo("main");
        assertThat(runs.get(0).path("versionNumber").asInt()).isEqualTo(12);
        assertThat(runs.get(1).path("versionNumber").asInt()).isEqualTo(11);
        // 어느 main commit 인지 남지 않은 run 도 칸은 있다 — 빠진 칸은 "모름" 과 구분되지 않는다
        assertThat(runs.get(2).has("versionNumber")).isTrue();
        assertThat(runs.get(2).path("versionNumber").isNull()).isTrue();
    }

    private static EvalRunSummaryDto summary(Long id, Integer versionNumber) {
        return EvalRunSummaryDto.builder().id(id).startedAt(LocalDateTime.now()).universeId(UNIVERSE)
                .branchName("main").versionNumber(versionNumber)
                .status(EvalRunStatus.COMPLETED).totalCount(3).passCount(3).build();
    }
}
