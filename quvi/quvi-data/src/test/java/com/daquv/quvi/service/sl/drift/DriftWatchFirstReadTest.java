package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — turning Drift Watch on, for the Universe or for a DB Source it had left out, starts a read at once
 * instead of waiting a period; saving with no switch turned on reads nothing. With Run now gone, nothing else would read
 * a Universe just turned on before the schedule does.
 *
 * Rule: SL-I67
 */
class DriftWatchFirstReadTest {

    private static final long UNIVERSE = 7L;

    private final DriftWatchStore store = mock(DriftWatchStore.class);
    private final DriftWatchService scanner = mock(DriftWatchService.class);
    private final SchedulerLockService lock = mock(SchedulerLockService.class);
    private final List<Object> published = new ArrayList<>();
    private DriftWatchService service;
    private DriftWatchRunner runner;

    @BeforeEach
    void setUp() {
        UniverseSourceViewService sources = mock(UniverseSourceViewService.class);
        when(sources.dbSourcesOf(UNIVERSE)).thenReturn(List.of(source(51L), source(52L)));
        service = new DriftWatchService(store, mock(DriftDetector.class), mock(SlVersionQueryService.class),
                mock(SemanticTableRepository.class), mock(SemanticColumnRepository.class),
                mock(ColumnDescriptionHelper.class), mock(TableSourceCommentHelper.class), sources,
                mock(UniverseRepository.class), published::add, 86_400_000L);
        InstanceIdProvider instance = mock(InstanceIdProvider.class);
        when(instance.get()).thenReturn("i-1");
        when(lock.tryAcquire(anyString(), anyString(), anyLong())).thenReturn(true);
        runner = new DriftWatchRunner(lock, instance, scanner, store, mock(UniverseRepository.class), 3600,
                86_400_000L, 3_600_000L);
    }

    @AfterEach
    void tearDown() {
        runner.shutdown();
    }

    @Test
    void turningTheUniverseOn_readsItAtOnce() {
        when(store.settings(UNIVERSE)).thenReturn(DriftWatchSettings.OFF);

        service.saveSettings(UNIVERSE, true, List.of());
        published.forEach(e -> runner.onTurnedOn((DriftWatchTurnedOn) e));

        verify(scanner, timeout(5_000)).scan(UNIVERSE);
        verify(lock, timeout(5_000)).release(anyString(), anyString());
    }

    @Test
    void puttingBackALeftOutDbSource_readsAtOnce() {
        when(store.settings(UNIVERSE)).thenReturn(new DriftWatchSettings(true, List.of(52L)));

        service.saveSettings(UNIVERSE, true, List.of());

        assertThat(published).containsExactly(new DriftWatchTurnedOn(UNIVERSE));
    }

    @Test
    void savingWithNoSwitchTurnedOn_readsNothing() {
        when(store.settings(UNIVERSE)).thenReturn(new DriftWatchSettings(true, List.of()));

        service.saveSettings(UNIVERSE, true, List.of(52L));
        service.saveSettings(UNIVERSE, false, List.of());

        assertThat(published).isEmpty();
    }

    private static UniverseSourceDto source(long id) {
        return UniverseSourceDto.builder().universeSourceId(id).label("s" + id).dbConnectionId(id + 100)
                .connectionType("JDBC").build();
    }
}
