package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 해체 중인 Universe 에는 Drift Watch 가 감지 결과를 쓰지 않는다. 바퀴를 고를 때 빼고, 고른 뒤 고객 DB 를
 * 읽는 사이 해체가 시작됐어도 쓰지 않는다. 그 사이 쓴 행은 이미 지난 해체 단계에 남아 재실행이 끝나도 지워지지 않는다.
 *
 * Rule: UNI-I12
 */
class DriftWatchDissolvingTest {

    @Test
    void periodicRound_skipsAUniverseBeingDissolved() {
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.findAll()).thenReturn(List.of(universe(1L), dissolving(2L)));
        DriftWatchStore store = mock(DriftWatchStore.class);
        Map<Long, DriftWatchSettings> enabled = new LinkedHashMap<>();
        enabled.put(1L, new DriftWatchSettings(true, List.of()));
        enabled.put(2L, new DriftWatchSettings(true, List.of()));
        when(store.enabledUniverses()).thenReturn(enabled);
        when(store.state(anyLong())).thenReturn(new DriftWatchState());
        SchedulerLockService lock = mock(SchedulerLockService.class);
        when(lock.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(lock.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        DriftWatchService service = mock(DriftWatchService.class);

        new DriftWatchRunner(lock, instance, service, store, universes, 3600, 86_400_000L, 3_600_000L)
                .runDue();

        verify(service).scan(1L);
        verify(service, never()).scan(2L);
    }

    @Test
    void aScanWhoseUniverseIsMarkedBeforeItWrites_writesNothing() {
        UniverseRepository universes = mock(UniverseRepository.class);
        Universe universe = universe(7L);
        when(universes.findById(7L)).thenReturn(Optional.of(universe));
        DriftWatchStore store = mock(DriftWatchStore.class);
        when(store.settings(7L)).thenReturn(new DriftWatchSettings(true, List.of()));
        when(store.stateToRewrite(7L)).thenReturn(new DriftWatchState());
        UniverseSourceViewService sources = mock(UniverseSourceViewService.class);
        SlVersionQueryService versions = mock(SlVersionQueryService.class);
        // 고객 DB 를 읽는 동안 해체가 시작된 자리 — 읽기는 이 바퀴가 Universe 를 고른 뒤에 일어난다.
        when(versions.findMainVersion(7L)).thenAnswer(inv -> {
            universe.markDeleting();
            return Optional.empty();
        });
        DriftWatchService service = new DriftWatchService(store, mock(DriftDetector.class), versions,
                mock(SemanticTableRepository.class), mock(SemanticColumnRepository.class),
                mock(ColumnDescriptionHelper.class), mock(TableSourceCommentHelper.class), sources, universes,
                event -> { }, 86_400_000L);

        service.scan(7L);

        verify(store, never()).saveState(anyLong(), any());
    }

    private static Universe universe(Long id) {
        Universe universe = Universe.builder().name("u" + id).build();
        ReflectionTestUtils.setField(universe, "universeId", id);
        return universe;
    }

    private static Universe dissolving(Long id) {
        Universe universe = universe(id);
        universe.markDeleting();
        return universe;
    }
}
