package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12-13 (#10186) a long Korean failure reason was cut by characters, overflowed Oracle's
 * byte-counted 2000 column (ORA-12899), and the failed save of the run's end left its Pipeline's running mark held, so
 * the Pipeline never ran again until the stale limit. A failure reason now fits its column in bytes, and a run whose end
 * cannot be saved still releases the mark.
 */
class PipelineRunEndAlwaysReleasesTheMarkTest {

    private static final long PIPELINE = 3L;
    private static final long RUN = 11L;
    private static final int REASON_BYTES = 2000;

    private final PipelineRepository pipelines = mock(PipelineRepository.class);
    private final PipelineRunRepository runs = mock(PipelineRunRepository.class);
    private final PipelineDefinitionStore store = mock(PipelineDefinitionStore.class);
    private final PipelineRunner runner = new PipelineRunner(pipelines, runs, mock(PipelineRunStreamRepository.class),
            mock(PipelineQuarantineRepository.class), mock(PipelineObjectRepository.class),
            mock(DbSourceRepository.class), store, mock(PipelineCursorStore.class), mock(EgressHttpClient.class),
            mock(DbSourceFetcher.class), mock(TargetTableReader.class), mock(PipelineTargetConnection.class),
            mock(ProxyService.class), JsonMappers.DEFAULT, new InstanceIdProvider("i1"), 1);
    private final PipelineRun run = PipelineRun.builder().pipelineRunId(RUN).pipelineId(PIPELINE)
            .trigger(PipelineRunTrigger.RUN_NOW).startedBy("user1").state(PipelineRunState.RUNNING)
            .runDate(LocalDate.of(2026, 12, 1)).startedAt(LocalDateTime.now()).build();
    private final List<String> savedReasons = new ArrayList<>();
    private final AtomicBoolean released = new AtomicBoolean();

    @BeforeEach
    void setUp() {
        runner.wire(null, null, null, null, null);
        when(runs.findById(RUN)).thenReturn(Optional.of(run));
        when(runs.stateOf(RUN)).thenReturn(Optional.of(PipelineRunState.RUNNING));
        when(pipelines.findById(PIPELINE)).thenReturn(Optional.of(Pipeline.builder().pipelineId(PIPELINE)
                .name("sales").sourceKind(PipelineSourceKind.DB).targetDbSourceId(5L).savedBy("user1").build()));
        when(pipelines.clearRunning(PIPELINE, RUN)).thenAnswer(inv -> {
            released.set(true);
            return 1;
        });
        when(store.read(PIPELINE)).thenThrow(new PipelineRunFailure("원천이 돌려준 응답을 읽지 못했습니다. ".repeat(100)));
    }

    @AfterEach
    void tearDown() {
        runner.stop();
    }

    private void endWrites(boolean firstFails, boolean secondFails) {
        int[] calls = {0};
        when(runs.end(anyLong(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            savedReasons.add(inv.getArgument(4));
            boolean fails = ++calls[0] == 1 ? firstFails : secondFails;
            if (fails) throw new DataIntegrityViolationException("ORA-12899: value too large for column");
            return 1;
        });
    }

    @Test
    void aLongKoreanReasonFitsItsColumnInBytes() {
        endWrites(false, false);

        runner.execute(PIPELINE, RUN);

        assertThat(savedReasons).hasSize(1);
        String reason = savedReasons.get(0);
        assertThat(Utf8Text.exceedsBytes(reason, REASON_BYTES)).isFalse();
        assertThat(reason).startsWith("원천이 돌려준 응답을").endsWith("…");
        assertThat(PipelineRunner.cut("짧은 사유")).isEqualTo("짧은 사유");
        assertThat(released).isTrue();
    }

    @Test
    void anEndThatCannotBeSavedIsSavedAgainWithTheFixedWordingAndTheMarkIsReleased() {
        endWrites(true, false);

        runner.execute(PIPELINE, RUN);

        assertThat(savedReasons).hasSize(2);
        assertThat(savedReasons.get(1)).startsWith(PipelineRunner.SERVER_ERROR);
        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(released).isTrue();
    }

    @Test
    void anEndThatCannotBeSavedAtAllStillReleasesTheMark() {
        endWrites(true, true);

        runner.execute(PIPELINE, RUN);

        assertThat(released).isTrue();
    }
}
