package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 정합은 lease 를 잡은 한 주체만 돈다. lease 는 Document Query 하나를 덮게 문장마다 연장되고, 연장이
 * 실패하면 거기서 멈춘다. 관측은 active main 의 문장만 따른다 — Branch 의 문장은 문서를 세우지도 은퇴시키지도 않고, 문장이
 * 어느 Version 에도 남지 않아도 서 있는 문서가 있으면 주기 정합이 그 Universe 를 돌아 거둔 문장의 문서를 은퇴시킨다.
 *
 * Rule: DOC-I9, DOC-I19
 */
class DocumentRefreshRunnerTest {

    private static final long MAIN = 100L;

    private final DocumentIndexService index = mock(DocumentIndexService.class);
    private final DocumentReconcileService reconcile = mock(DocumentReconcileService.class);
    private final DocumentVersions versions = mock(DocumentVersions.class);
    private final SchedulerLockService locks = mock(SchedulerLockService.class);
    private final InstanceIdProvider instance = mock(InstanceIdProvider.class);
    private final DocumentQueryRepository queries = mock(DocumentQueryRepository.class);
    private final UniverseRepository universes = mock(UniverseRepository.class);
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private DocumentRefreshRunner runner;

    @BeforeEach
    void setUp() {
        when(instance.get()).thenReturn("node-a");
        when(versions.activeMain(1L)).thenReturn(Optional.of(MAIN));
        Universe universe = Universe.builder().name("u").build();
        ReflectionTestUtils.setField(universe, "universeId", 1L);
        when(universes.findAll()).thenReturn(List.of(universe));
        when(universes.findById(1L)).thenReturn(Optional.of(universe));
        runner = new DocumentRefreshRunner(index, reconcile, versions, locks, instance, queries, universes, documents);
    }

    @Test
    @DisplayName("lease 를 못 잡으면 아무것도 하지 않는다")
    void withoutTheLeaseNothingRuns() {
        when(locks.tryAcquire(eq(SchedulerLock.LOCK_DOCUMENT_INDEX), eq("node-a"), anyLong())).thenReturn(false);

        assertThat(runner.run(DocumentQuery.builder().id(9L).ref(9L).universeId(1L).build())).isEmpty();
        verify(index, never()).refresh(any(), anyBoolean());
    }

    @Test
    @DisplayName("lease 는 바퀴에 한 번 잡고 문장마다 연장하며, 문장 사이에 다른 주체가 인계해 연장이 실패하면 거기서 멈춘다")
    void theCycleStopsWhereTheLeaseIsLost() {
        DocumentQuery first = DocumentQuery.builder().id(1L).ref(1L).universeId(1L).versionId(MAIN).name("a").build();
        DocumentQuery second = DocumentQuery.builder().id(2L).ref(2L).universeId(1L).versionId(MAIN).name("b").build();
        DocumentQuery onBranch = DocumentQuery.builder().id(3L).ref(1L).universeId(1L).versionId(200L).name("a").build();
        when(queries.findAll()).thenReturn(List.of(first, second, onBranch));
        when(queries.findByVersionIdOrderByNameAsc(MAIN)).thenReturn(List.of(first, second));
        // 다시 잡기는 소유자를 보지 않아 인계한 주체가 문장 사이에 lease 를 놓아 둔 순간이면 성공한다 — 멈추게 하는 것은 연장뿐이다.
        when(locks.tryAcquire(eq(SchedulerLock.LOCK_DOCUMENT_INDEX), eq("node-a"), anyLong())).thenReturn(true);
        when(locks.tryRenew(eq(SchedulerLock.LOCK_DOCUMENT_INDEX), eq("node-a"), anyLong()))
                .thenReturn(true, true, false);
        when(index.refresh(first, false)).thenReturn(new DocumentIndexService.Refreshed(3, 1, 0, 0, 0, false));

        Optional<DocumentIndexService.Refreshed> result = runner.runAll();

        assertThat(result).isPresent();
        assertThat(result.get().documents()).isEqualTo(3);
        verify(reconcile).reconcileWithdrawals(1L);
        verify(index).refresh(first, false);
        verify(index, never()).refresh(second, false);
        verify(index, never()).refresh(onBranch, false);
        verify(locks, times(1)).tryAcquire(eq(SchedulerLock.LOCK_DOCUMENT_INDEX), eq("node-a"), anyLong());
        verify(locks, times(1)).release(SchedulerLock.LOCK_DOCUMENT_INDEX, "node-a");
    }

    @Test
    @DisplayName("문장 행이 어느 Version 에도 남지 않아도 서 있는 문서가 있는 Universe 는 주기 정합이 돌아 거둔 문장을 판정한다")
    void aUniverseWithStandingDocumentsButNoQueryIsStillVisited() {
        when(queries.findAll()).thenReturn(List.of());
        when(queries.findByVersionIdOrderByNameAsc(MAIN)).thenReturn(List.of());
        when(documents.countByUniverseIdAndRetiredAtIsNull(1L)).thenReturn(2L);
        when(locks.tryAcquire(eq(SchedulerLock.LOCK_DOCUMENT_INDEX), eq("node-a"), anyLong())).thenReturn(true);
        when(locks.tryRenew(eq(SchedulerLock.LOCK_DOCUMENT_INDEX), eq("node-a"), anyLong())).thenReturn(true);
        when(reconcile.reconcileWithdrawals(1L)).thenReturn(2);

        Optional<DocumentIndexService.Refreshed> result = runner.runAll();

        assertThat(result).isPresent();
        assertThat(result.get().retired()).isEqualTo(2);
    }
}
