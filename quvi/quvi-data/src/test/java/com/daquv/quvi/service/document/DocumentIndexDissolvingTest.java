package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 해체 중인 Universe 에는 Document Index 가 문서를 세우거나 거두지 않는다. 바퀴를 고를 때 빼고, 바퀴가 도는
 * 사이 해체가 시작되면 다음 문장에서 멈춘다. 그 사이 세운 행은 이미 지난 해체 단계에 남아 재실행이 끝나도 지워지지 않는다.
 *
 * Rule: UNI-I12
 */
class DocumentIndexDissolvingTest {

    private static final long MAIN = 100L;

    private final UniverseRepository universes = mock(UniverseRepository.class);
    private final Universe live = universe(1L);

    @BeforeEach
    void setUp() {
        when(universes.findById(1L)).thenReturn(Optional.of(live));
    }

    @Test
    void periodicRound_skipsAUniverseBeingDissolved() {
        Universe dissolving = universe(2L);
        dissolving.markDeleting();
        when(universes.findAll()).thenReturn(List.of(live, dissolving));
        when(universes.findById(2L)).thenReturn(Optional.of(dissolving));
        DocumentQueryRepository queries = mock(DocumentQueryRepository.class);
        when(queries.findAll()).thenReturn(List.of(query(1L, 1L, "a"), query(2L, 2L, "b")));
        DocumentReconcileService reconcile = mock(DocumentReconcileService.class);

        runner(mock(DocumentIndexService.class), reconcile, queries).runAll();

        verify(reconcile).reconcileWithdrawals(1L);
        verify(reconcile, never()).reconcileWithdrawals(2L);
    }

    @Test
    void aMarkSetBetweenQueries_stopsTheRoundBeforeTheNextQuery() {
        DocumentQuery first = query(1L, 1L, "a");
        DocumentQuery second = query(2L, 1L, "b");
        DocumentQueryRepository queries = mock(DocumentQueryRepository.class);
        when(queries.findByVersionIdOrderByNameAsc(MAIN)).thenReturn(List.of(first, second));
        DocumentIndexService index = mock(DocumentIndexService.class);
        when(index.refresh(first, false)).thenAnswer(inv -> {
            live.markDeleting();
            return new DocumentIndexService.Refreshed(1, 0, 0, 0, 0, false);
        });

        runner(index, mock(DocumentReconcileService.class), queries).runUniverse(1L, false);

        verify(index).refresh(first, false);
        verify(index, never()).refresh(second, false);
    }

    private DocumentRefreshRunner runner(DocumentIndexService index, DocumentReconcileService reconcile,
                                         DocumentQueryRepository queries) {
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.activeMain(anyLong())).thenReturn(Optional.of(MAIN));
        SchedulerLockService locks = mock(SchedulerLockService.class);
        when(locks.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(locks.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("node-a");
        return new DocumentRefreshRunner(index, reconcile, versions, locks, instance, queries, universes,
                mock(DocumentRepository.class));
    }

    private static DocumentQuery query(long id, long universeId, String name) {
        return DocumentQuery.builder().id(id).ref(id).universeId(universeId).versionId(MAIN).name(name)
                .keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("curator").build();
    }

    private static Universe universe(Long id) {
        Universe universe = Universe.builder().name("u" + id).build();
        ReflectionTestUtils.setField(universe, "universeId", id);
        return universe;
    }
}
