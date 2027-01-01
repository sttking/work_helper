package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.DbSourceRead;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbType;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a Stream whose Sync Mode changes the target's rows and whose target can no longer run a write in
 * one transaction (its DB Source was changed to such a database after the save) fails before it touches the target, so
 * a failure cannot leave the new table half-changed; a full refresh overwrite Stream there still loads.
 *
 * Rule: DP-I3
 */
class PipelineRunNeedsATransactionalTargetTest {

    private static final long PIPELINE = 3L;
    private static final long RUN = 11L;
    private static final long TARGET = 5L;
    private static final long SOURCE = 6L;

    private final PipelineRepository pipelines = mock(PipelineRepository.class);
    private final PipelineRunRepository runs = mock(PipelineRunRepository.class);
    private final PipelineRunStreamRepository runStreams = mock(PipelineRunStreamRepository.class);
    private final DbSourceRepository dbSources = mock(DbSourceRepository.class);
    private final PipelineDefinitionStore store = mock(PipelineDefinitionStore.class);
    private final DbSourceFetcher fetcher = mock(DbSourceFetcher.class);
    private final PipelineTargetConnection targets = mock(PipelineTargetConnection.class);
    private final DbSource target = mock(DbSource.class);
    private final PipelineRunner runner = new PipelineRunner(pipelines, runs, runStreams,
            mock(PipelineQuarantineRepository.class), mock(PipelineObjectRepository.class), dbSources, store,
            mock(PipelineCursorStore.class), mock(EgressHttpClient.class), fetcher, mock(TargetTableReader.class),
            targets, mock(ProxyService.class), JsonMappers.DEFAULT, new InstanceIdProvider("i1"), 1);
    private final AtomicBoolean touchedTarget = new AtomicBoolean();
    private final PipelineRun run = PipelineRun.builder().pipelineRunId(RUN).pipelineId(PIPELINE)
            .trigger(PipelineRunTrigger.RUN_NOW).startedBy("user1").state(PipelineRunState.RUNNING)
            .runDate(LocalDate.of(2026, 12, 1)).startedAt(LocalDateTime.now()).build();

    @AfterEach
    void tearDown() {
        runner.stop();
    }

    @ParameterizedTest
    @EnumSource(value = SyncMode.class, names = "FULL_REFRESH_OVERWRITE", mode = EnumSource.Mode.EXCLUDE)
    void aStreamThatChangesRowsOnANonTransactionalTargetFailsWithoutTouchingIt(SyncMode mode) {
        given(mode, DbType.CLICKHOUSE);

        runner.execute(PIPELINE, RUN);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("full refresh overwrite 만 실을 수 있습니다");
        assertThat(touchedTarget).isFalse();
    }

    @Test
    void anOverwriteStreamOnANonTransactionalTargetStillLoads() {
        given(SyncMode.FULL_REFRESH_OVERWRITE, DbType.CLICKHOUSE);

        runner.execute(PIPELINE, RUN);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(touchedTarget).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = SyncMode.class, names = {"FULL_REFRESH_APPEND", "INCREMENTAL_DEDUP"})
    void aStreamThatChangesRowsOnATransactionalTargetLoads(SyncMode mode) {
        given(mode, DbType.POSTGRESQL);

        runner.execute(PIPELINE, RUN);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(touchedTarget).isTrue();
    }

    private void given(SyncMode mode, DbType type) {
        runner.wire(null, null, null, null, null);
        when(runs.findById(RUN)).thenReturn(Optional.of(run));
        when(runs.stateOf(RUN)).thenReturn(Optional.of(PipelineRunState.RUNNING));
        when(runStreams.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(pipelines.findById(PIPELINE)).thenReturn(Optional.of(Pipeline.builder().pipelineId(PIPELINE)
                .name("sales").sourceKind(PipelineSourceKind.DB).targetDbSourceId(TARGET).targetSchema("demo")
                .savedBy("user1").build()));
        Column code = Column.of("code", NeutralType.TEXT, 10, null, null, null, null);
        Column seq = Column.of("seq", NeutralType.BIGINT, null, null, null, null, null);
        List<String> keys = mode == SyncMode.INCREMENTAL_DEDUP || mode == SyncMode.HISTORY ? List.of("code") : List.of();
        when(store.read(PIPELINE)).thenReturn(new PipelineDefinition(null, new DbSourceRead(SOURCE, "SELECT 1"),
                List.of(PipelineRunHarness.stream("sales", mode, List.of(code, seq), keys, null))));
        when(store.readShape(any(), any())).thenReturn(PipelineDefinitionStore.ShapeChanges.none());
        when(fetcher.fetch(any(), any(), any(), any(), anyLong(), any())).thenReturn(0);
        when(dbSources.findById(TARGET)).thenReturn(Optional.of(target));
        when(dbSources.findById(SOURCE)).thenReturn(Optional.of(mock(DbSource.class)));
        when(target.getId()).thenReturn(TARGET);
        when(target.isActive()).thenReturn(true);
        when(target.sameTarget(target)).thenReturn(true);
        when(target.getWritesEnabled()).thenReturn(true);
        when(target.transport()).thenReturn(DbTransport.JDBC);
        when(target.getDbType()).thenReturn(type);
        when(targets.inTarget(any(), any(), any())).thenAnswer(inv -> {
            touchedTarget.set(true);
            return 0L;
        });
    }
}
