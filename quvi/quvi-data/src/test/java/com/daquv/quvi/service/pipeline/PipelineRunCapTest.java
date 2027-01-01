package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.ProxyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * invariant — a run beyond the deployment's concurrent run cap stays WAITING, and slots go to waiting runs in the order
 * they became due or were pressed; every cap is bounded.
 *
 * Rule: DP-I21
 */
class PipelineRunCapTest {

    private final List<PipelineRun> stored = new ArrayList<>();

    private PipelineRunner runner(int cap) {
        PipelineRunRepository runs = mock(PipelineRunRepository.class);
        when(runs.countByState(any())).thenAnswer(inv -> stored.stream()
                .filter(r -> r.getState() == inv.getArgument(0)).count());
        when(runs.findByStateOrderByPipelineRunIdAsc(any())).thenAnswer(inv -> stored.stream()
                .filter(r -> r.getState() == inv.getArgument(0)).toList());
        when(runs.promote(anyLong(), any(), any(), any())).thenAnswer(inv -> {
            for (PipelineRun r : stored) {
                if (r.getPipelineRunId().equals(inv.getArgument(0)) && r.getState() == inv.getArgument(1)) {
                    r.setState(inv.getArgument(2));
                    return 1;
                }
            }
            return 0;
        });
        // 기다리는 실행마다 제 Pipeline 의 실행 중 표시를 쥐고 있다.
        PipelineRepository pipelines = mock(PipelineRepository.class);
        when(pipelines.claimOwner(anyLong(), anyLong(), any(), any(), any())).thenReturn(1);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i1");
        when(instance.bootId()).thenReturn("b1");
        return new PipelineRunner(pipelines, runs, mock(PipelineRunStreamRepository.class),
                mock(PipelineQuarantineRepository.class), mock(PipelineObjectRepository.class),
                mock(DbSourceRepository.class), mock(PipelineDefinitionStore.class), mock(PipelineCursorStore.class),
                mock(EgressHttpClient.class), mock(DbSourceFetcher.class), mock(TargetTableReader.class),
                mock(PipelineTargetConnection.class),
                mock(ProxyService.class), new ObjectMapper(), instance, cap);
    }

    private PipelineRun run(long id, PipelineRunState state) {
        PipelineRun r = PipelineRun.builder().pipelineRunId(id).pipelineId(100 + id).trigger(PipelineRunTrigger.RUN_NOW)
                .state(state).runDate(LocalDate.of(2026, 12, 1)).startedAt(LocalDateTime.now()).build();
        stored.add(r);
        return r;
    }

    @Test
    void aRunBeyondTheCapWaits() {
        PipelineRunner runner = runner(2);
        run(1, PipelineRunState.RUNNING);
        run(2, PipelineRunState.RUNNING);
        PipelineRun waiting = run(3, PipelineRunState.WAITING);

        assertThat(runner.promoteWaiting()).isEmpty();
        assertThat(waiting.getState()).isEqualTo(PipelineRunState.WAITING);
    }

    @Test
    void aFreedSlotGoesToTheRunThatWaitedLongest() {
        PipelineRunner runner = runner(2);
        run(1, PipelineRunState.RUNNING);
        PipelineRun older = run(2, PipelineRunState.WAITING);
        PipelineRun newer = run(3, PipelineRunState.WAITING);

        assertThat(runner.promoteWaiting()).extracting(PipelineRun::getPipelineRunId).containsExactly(2L);
        assertThat(older.getState()).isEqualTo(PipelineRunState.RUNNING);
        assertThat(newer.getState()).isEqualTo(PipelineRunState.WAITING);
    }

    @Test
    void everyCapIsBounded() {
        PipelineRunner runner = runner(Integer.MAX_VALUE);
        assertThat(runner.concurrentRuns()).isEqualTo(PipelineRunner.MAX_CONCURRENT_RUNS);
        assertThat(runner(0).concurrentRuns()).isEqualTo(1);
        runner.setFetchParallelism(10_000);
        runner.setStreamMaxRows(Long.MAX_VALUE);
        assertThat(runner.fetchParallelism()).isEqualTo(PipelineRunner.MAX_FETCH_PARALLELISM);
        assertThat(runner.streamMaxRows()).isEqualTo(PipelineRunner.MAX_STREAM_ROWS);
    }
}
