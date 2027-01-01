package com.daquv.quvi.controller;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.filter.InFlightRequests;
import com.daquv.quvi.dto.common.InstanceStateResponse;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileAutoCollector;
import com.daquv.quvi.service.columnprofile.ColumnProfileCollectionService;
import com.daquv.quvi.service.columnprofile.ColumnProfileStore;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets;
import com.daquv.quvi.service.pipeline.PipelineScheduler;
import com.daquv.quvi.service.queryguard.QueryGuardLiveCycleRegistry;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.WorkHeldHere;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingAutoCollector;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingStatusService;
import com.daquv.quvi.service.sl.retrieval.GoldCaseLoader;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuneJobManager;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 배포는 이 답을 보고 옛 instance 를 멈춘다. 답하는 중인 요청(비동기로 나가는 파일 포함)과 배경 작업(lease 를 쥔 것, Pipeline 실행, Query Guard 사이클,
 * Code Mapping·Column Profile 예약 수집, 가중치 재탐색)이 하나라도 있으면 멈춰도 된다고 하지 않고, 끝이 없는 알림 스트림은 붙잡지 않는다. 비밀값 없이는 아무것도 말하지 않는다.
 *
 * Rule: DEP-D27
 */
class ADeploymentAsksWhatIsLeftTest {

    private final InFlightRequests requests = new InFlightRequests();
    private final LeaseService leases = mock(LeaseService.class);
    private final InstanceIdProvider self = new InstanceIdProvider("data-a");
    private final PipelineRepository pipelines = mock(PipelineRepository.class);
    private final QueryGuardLiveCycleRegistry cycles = new QueryGuardLiveCycleRegistry();
    private final InstanceController door = door("secret");

    private InstanceController door(String key) {
        return new InstanceController(self, requests,
                List.of(leases, new PipelineScheduler(pipelines, null, self, null), cycles), key);
    }

    private InstanceStateResponse ask() {
        return door.state("Bearer secret").getBody();
    }

    private MockHttpServletRequest call(String path, FilterChain during) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v3" + path);
        request.setContextPath("/v3");
        request.setAsyncSupported(true);
        requests.doFilter(request, new MockHttpServletResponse(), during);
        return request;
    }

    @Test
    void aRequestBeingAnsweredHoldsTheInstance() throws Exception {
        call("/mcp/data", (req, res) -> {
            assertThat(ask().requests()).isEqualTo(1);
            assertThat(ask().drained()).isFalse();
        });
        assertThat(ask().drained()).isTrue();

        assertThatThrownBy(() -> call("/mcp/data", (req, res) -> {
            throw new IllegalStateException("boom");
        })).hasMessage("boom");
        assertThat(ask().drained()).isTrue();
    }

    @Test
    void aFileStillGoingOutHoldsItAndAnOpenStreamDoesNot() throws Exception {
        MockHttpServletRequest file = call("/files/1", (req, res) -> req.startAsync(req, res));
        assertThat(ask().requests()).isEqualTo(1);
        ((MockAsyncContext) file.getAsyncContext()).complete();
        assertThat(ask().requests()).isZero();

        call("/mcp/data", (req, res) -> {
            res.setContentType("text/event-stream");
            req.startAsync(req, res);
        });
        assertThat(ask().requests()).isZero();
    }

    @Test
    void workUnderALeaseHoldsIt() {
        when(leases.heldHere()).thenReturn(2L);
        assertThat(ask().jobs()).isEqualTo(2);
        assertThat(ask().drained()).isFalse();
    }

    @Test
    void aPipelineRunOrAQueryGuardCycleHoldsItWithoutALease() {
        when(pipelines.countRunningOwnedBy("data-a", self.bootId())).thenReturn(1L);
        assertThat(ask().jobs()).isEqualTo(1);
        assertThat(ask().drained()).isFalse();
        when(pipelines.countRunningOwnedBy("data-a", self.bootId())).thenReturn(0L);
        assertThat(ask().drained()).isTrue();

        cycles.enter("run-1");
        assertThat(ask().drained()).isFalse();
        cycles.leave("run-1");
        assertThat(ask().drained()).isTrue();
    }

    @Test
    void aScheduledCollectionHoldsItUntilItEnds() throws Exception {
        UniverseRepository universes = mock(UniverseRepository.class);
        CodeMappingAutoCollector codes = new CodeMappingAutoCollector(universes, mock(SlVersionService.class),
                mock(CodeMappingRepository.class), mock(CodeCollectionRepository.class),
                mock(CodeMappingStatusService.class), mock(CodeMappingCollectionService.class));
        holdsWhileItsTickRuns(universes, codes, codes::tick);

        ColumnProfileAutoCollector profiles = new ColumnProfileAutoCollector(universes, mock(SlVersionService.class),
                mock(LayerVersionRepository.class), mock(ColumnProfileTargets.class), mock(ColumnProfileRepository.class),
                mock(ColumnProfileStore.class), mock(ColumnProfileCollectionService.class));
        holdsWhileItsTickRuns(universes, profiles, profiles::tick);
    }

    private void holdsWhileItsTickRuns(UniverseRepository universes, WorkHeldHere collector, Runnable tick)
            throws Exception {
        CountDownLatch finish = new CountDownLatch(1);
        when(universes.findAll()).thenAnswer(inv -> {
            finish.await(10, TimeUnit.SECONDS);
            return List.<Universe>of();
        });
        assertThat(stateWith(collector).drained()).isTrue();

        tick.run();
        assertThat(stateWith(collector).jobs()).isEqualTo(1);
        assertThat(stateWith(collector).drained()).isFalse();

        finish.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!stateWith(collector).drained() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(stateWith(collector).drained()).isTrue();
    }

    @Test
    void anAutoTuneJobHoldsItFromTheMomentItWaits() {
        List<Runnable> waiting = new ArrayList<>();
        RetrievalAutoTuneJobManager tuning = new RetrievalAutoTuneJobManager(
                mock(RetrievalAutoTuner.class), mock(GoldCaseLoader.class), waiting::add);
        assertThat(stateWith(tuning).drained()).isTrue();

        tuning.start(1L);
        assertThat(stateWith(tuning).jobs()).isEqualTo(1);
        assertThat(stateWith(tuning).drained()).isFalse();

        // 측정이 결과를 내지 못해 FAILED 로 닫힌다 — 끝난 job 은 보관돼 있어도 붙잡지 않는다.
        waiting.get(0).run();
        assertThat(stateWith(tuning).drained()).isTrue();
    }

    private InstanceStateResponse stateWith(WorkHeldHere work) {
        return new InstanceController(self, requests, List.of(work), "secret").state("Bearer secret").getBody();
    }

    @Test
    void askingIsNotWorkAndNeedsTheSecret() throws Exception {
        call("/internal/instance", (req, res) -> assertThat(ask().requests()).isZero());
        assertThat(door.state(null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(door.state("Bearer other").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(door("").state("Bearer ").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
