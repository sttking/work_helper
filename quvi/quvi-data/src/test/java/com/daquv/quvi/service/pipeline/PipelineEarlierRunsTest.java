package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.repository.PipelineRunRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 상한에서 멈춘 실행의 원본이 남아 있으면, 그 뒤에 원본 없는 SKIPPED 실행이 몇이 서든 다음 실행이 그 실행을 이어 받을
 * 앞 실행으로 찾는다.
 * Rule: DP-I28
 */
class PipelineEarlierRunsTest extends BaseIntegrationTest {

    private static final long PIPELINE_ID = 987_654_321L;
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 1, 1, 0);

    @Autowired private PipelineRunner runner;
    @Autowired private PipelineRunRepository runs;

    private PipelineRun run(PipelineRunState state, boolean rawKept, int minutes) {
        return runs.saveAndFlush(PipelineRun.builder().pipelineId(PIPELINE_ID).trigger(PipelineRunTrigger.SCHEDULE)
                .state(state).rawKept(rawKept).runDate(LocalDate.of(2026, 12, 1))
                .startedAt(START.plusMinutes(minutes)).build());
    }

    @Test
    void skippedRunsDoNotHideAStoppedRunWhoseRawIsKept() {
        PipelineRun older = run(PipelineRunState.BUDGET_STOPPED, true, 0);
        PipelineRun stopped = run(PipelineRunState.BUDGET_STOPPED, true, 10);
        for (int i = 1; i <= 12; i++) run(PipelineRunState.SKIPPED, false, 10 + 10 * i);
        PipelineRun next = run(PipelineRunState.RUNNING, true, 140);

        assertThat(runner.earlierRuns(Pipeline.builder().pipelineId(PIPELINE_ID).build(), next))
                .extracting(PipelineRun::getPipelineRunId)
                .containsExactly(stopped.getPipelineRunId(), older.getPipelineRunId());
    }
}
