package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 해체 중인 Universe 에는 백그라운드 점검이 아무것도 쓰지 않는다. 점검이 그 Universe 에 남긴 탐지는 이미 지난
 * 해체 단계에 남아 재실행이 끝나도 지워지지 않는다.
 *
 * Rule: UNI-I12
 */
class AnomalyWatchSchedulerDeletingTest {

    @Test
    void tick_skipsAUniverseBeingDissolved() {
        Universe live = universe(1L);
        Universe dissolving = universe(2L);
        dissolving.markDeleting();
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.findAll()).thenReturn(List.of(live, dissolving));
        SchedulerLockService lock = mock(SchedulerLockService.class);
        when(lock.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        when(lock.tryRenew(anyString(), anyString(), anyLong())).thenReturn(true);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        AnomalyWatchService service = mock(AnomalyWatchService.class);

        new AnomalyWatchScheduler(universes, lock, instance, service, true, 300).runTick();

        verify(service).scan(1L);
        verify(service, never()).scan(2L);
    }

    @Test
    void writableIds_leavesOutOnlyTheDissolving() {
        Universe dissolving = universe(2L);
        dissolving.markDeleting();

        assertThat(Universe.writableIds(List.of(universe(1L), dissolving, universe(3L)))).containsExactly(1L, 3L);
    }

    private static Universe universe(Long id) {
        Universe universe = Universe.builder().name("u" + id).build();
        ReflectionTestUtils.setField(universe, "universeId", id);
        return universe;
    }
}
