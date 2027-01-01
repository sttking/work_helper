package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.bootstrap.SchedulerLockSentinelInitializer;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.ProxyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * invariant — a run starts only on top of no other run of the same Pipeline. A waiting run gets a slot only while it holds
 * its Pipeline's running mark, so presses that race the slot-giving never put a second run beside the first, and a
 * press that lost leaves no run behind. A run closed as UNKNOWN no longer blocks, and when its thread finally ends it
 * keeps UNKNOWN and leaves the newer run's mark alone.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 누름과 자리 나누기의 겹침은 커밋된 행과 실제 행 lock 이 있어야 재현된다. 시험의 실행기는 누름 뒤에
 * 자리를 나누지 않고, 자리를 얻은 실행도 띄우지 않는다.
 *
 * Rule: DP-I5
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class PipelineRunStartsOnceTest extends BaseIntegrationTest {

    private static final int PRESSES = 8;

    @Autowired private PipelineRepository pipelines;
    @Autowired private PipelineRunRepository runs;
    @Autowired private PipelineRunStreamRepository runStreams;
    @Autowired private PipelineQuarantineRepository quarantines;
    @Autowired private PipelineObjectRepository objects;
    @Autowired private DbSourceRepository dbSources;
    @Autowired private PipelineDefinitionStore store;
    @Autowired private PipelineCursorStore cursors;
    @Autowired private InstanceIdProvider instance;
    @Autowired private NamedLock namedLock;
    @Autowired private SchedulerLockSentinelInitializer sentinels;

    private final List<Long> created = new ArrayList<>();
    private PipelineRunner runner;

    @BeforeEach
    void runner() {
        sentinels.run(null);
        runner = new PipelineRunner(pipelines, runs, runStreams, quarantines, objects, dbSources, store, cursors,
                mock(EgressHttpClient.class), mock(DbSourceFetcher.class), mock(TargetTableReader.class),
                mock(PipelineTargetConnection.class), mock(ProxyService.class), new ObjectMapper(), instance,
                PipelineRunner.MAX_CONCURRENT_RUNS) {
            @Override
            public void dispatch() {
            }
        };
        runner.wire(namedLock, null, null, null, null);
    }

    @AfterEach
    void clear() {
        runner.stop();
        for (Long id : created) {
            runs.deleteByPipelineId(id);
            pipelines.deleteById(id);
        }
    }

    private Pipeline pipeline() {
        Pipeline p = pipelines.save(Pipeline.builder().name("starts-once-" + System.nanoTime())
                .sourceKind(PipelineSourceKind.DB).targetDbSourceId(-1L).savedBy("user1")
                .savedAt(LocalDateTime.now()).build());
        created.add(p.getPipelineId());
        return p;
    }

    private PipelineRun run(Pipeline p, PipelineRunState state) {
        return runs.save(PipelineRun.builder().pipelineId(p.getPipelineId()).trigger(PipelineRunTrigger.RUN_NOW)
                .startedBy("user1").state(state).runDate(LocalDate.now()).startedAt(LocalDateTime.now()).build());
    }

    private PipelineRun running(Pipeline p) {
        PipelineRun r = run(p, PipelineRunState.RUNNING);
        assertThat(pipelines.markRunning(p.getPipelineId(), r.getPipelineRunId(), instance.get(), instance.bootId(),
                LocalDateTime.now())).isEqualTo(1);
        return r;
    }

    private List<PipelineRun> promote() {
        return namedLock.inLock(SchedulerLock.LOCK_PIPELINE, runner::promoteWaiting);
    }

    private Long mark(Pipeline p) {
        return pipelines.findById(p.getPipelineId()).orElseThrow().getRunningRunId();
    }

    @Test
    void theProcessThatHoldsTheMarkCountsTheRunUntilItEnds() {
        Pipeline p = pipeline();
        long before = pipelines.countRunningOwnedBy(instance.get(), instance.bootId());
        PipelineRun r = running(p);

        assertThat(pipelines.countRunningOwnedBy(instance.get(), instance.bootId())).isEqualTo(before + 1);
        assertThat(pipelines.countRunningOwnedBy(instance.get(), "another-boot")).isZero();

        pipelines.clearRunning(p.getPipelineId(), r.getPipelineRunId());
        assertThat(pipelines.countRunningOwnedBy(instance.get(), instance.bootId())).isEqualTo(before);
    }

    @Test
    void aWaitingRunThatDoesNotHoldTheMarkNeverGetsASlot() {
        Pipeline p = pipeline();
        PipelineRun first = running(p);
        PipelineRun stray = run(p, PipelineRunState.WAITING);

        assertThat(promote()).extracting(PipelineRun::getPipelineRunId).doesNotContain(stray.getPipelineRunId());

        assertThat(runs.stateOf(stray.getPipelineRunId())).contains(PipelineRunState.UNKNOWN);
        assertThat(runs.stateOf(first.getPipelineRunId())).contains(PipelineRunState.RUNNING);
        assertThat(mark(p)).isEqualTo(first.getPipelineRunId());
    }

    @Test
    void pressesThatRaceTheSlotGivingPutNoSecondRunBesideTheFirst() throws Exception {
        Pipeline p = pipeline();
        Set<Long> started = ConcurrentHashMap.newKeySet();
        Set<Long> promoted = ConcurrentHashMap.newKeySet();
        AtomicBoolean pressing = new AtomicBoolean(true);
        CyclicBarrier together = new CyclicBarrier(PRESSES + 1);
        ExecutorService pool = Executors.newFixedThreadPool(PRESSES + 1);
        try {
            Future<?> slots = pool.submit(() -> {
                together.await(10, TimeUnit.SECONDS);
                while (pressing.get()) {
                    for (PipelineRun r : promote()) promoted.add(r.getPipelineRunId());
                }
                return null;
            });
            List<Future<?>> presses = new ArrayList<>();
            for (int i = 0; i < PRESSES; i++) {
                presses.add(pool.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    Optional<Long> id = runner.start(p.getPipelineId(),
                            PipelineRunner.RunSpec.of(PipelineRunTrigger.RUN_NOW, "user1"));
                    id.ifPresent(started::add);
                    return null;
                }));
            }
            for (Future<?> f : presses) f.get(60, TimeUnit.SECONDS);
            pressing.set(false);
            slots.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        for (PipelineRun r : promote()) promoted.add(r.getPipelineRunId());

        // 시험의 실행기는 실행을 띄우지 않으니 이긴 누름은 하나다. 공유 context 의 일정 tick 이 그 사이 이긴 실행을 띄워 끝내면 그
        // 뒤의 누름이 또 이길 수 있다 — 겹치지 않은 다음 실행이라 위반이 아니다.
        assertThat(started).isNotEmpty();
        assertThat(promoted).isSubsetOf(started);
        assertThat(runs.findByPipelineIdOrderByStartedAtDescPipelineRunIdDesc(p.getPipelineId()))
                .extracting(PipelineRun::getPipelineRunId).containsExactlyInAnyOrderElementsOf(started);
    }

    @Test
    void aRunClosedAsUnknownKeepsItWhenItsThreadEnds() {
        Pipeline p = pipeline();
        PipelineRun stuck = running(p);

        runner.closeUnknown(pipelines.findById(p.getPipelineId()).orElseThrow(), "실행이 제한 시간을 넘도록 끝나지 않았습니다.");
        Long next = runner.start(p.getPipelineId(), PipelineRunner.RunSpec.of(PipelineRunTrigger.RUN_NOW, "user1"))
                .orElseThrow();
        runner.execute(p.getPipelineId(), stuck.getPipelineRunId());

        PipelineRun stored = runs.findById(stuck.getPipelineRunId()).orElseThrow();
        assertThat(stored.getState()).isEqualTo(PipelineRunState.UNKNOWN);
        assertThat(stored.getFailureReason()).isEqualTo("실행이 제한 시간을 넘도록 끝나지 않았습니다.");
        assertThat(mark(p)).isEqualTo(next);
    }
}
