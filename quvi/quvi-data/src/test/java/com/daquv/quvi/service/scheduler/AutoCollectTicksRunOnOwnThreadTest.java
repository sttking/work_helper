package com.daquv.quvi.service.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileAutoCollector;
import com.daquv.quvi.service.columnprofile.ColumnProfileCollectionService;
import com.daquv.quvi.service.columnprofile.ColumnProfileStore;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingAutoCollector;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingStatusService;

/**
 * Purpose: invariant — Column Profile 과 Code Mapping 의 자동 수집 tick 은 고객 DB 를 오래 읽으므로 공유 스케줄러 스레드가 아니라
 * 자기 스레드에서 돈다. 공유 풀 4개 스레드를 수집이 잡으면 SSE heartbeat·relay drain 이 함께 멈춘다.
 */
class AutoCollectTicksRunOnOwnThreadTest {

    @Test
    void columnProfileTickRunsOffTheCallingThread() throws Exception {
        UniverseRepository universes = mock(UniverseRepository.class);
        AtomicReference<String> ranOn = new AtomicReference<>();
        CountDownLatch ran = new CountDownLatch(1);
        when(universes.findAll()).thenAnswer(inv -> {
            ranOn.set(Thread.currentThread().getName());
            ran.countDown();
            return List.<Universe>of();
        });
        ColumnProfileAutoCollector collector = new ColumnProfileAutoCollector(universes, mock(SlVersionService.class),
                mock(LayerVersionRepository.class), mock(ColumnProfileTargets.class), mock(ColumnProfileRepository.class),
                mock(ColumnProfileStore.class), mock(ColumnProfileCollectionService.class));

        collector.tick();

        assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(ranOn.get()).isEqualTo("column-profile-auto-collect");
    }

    @Test
    void codeMappingTickRunsOffTheCallingThread() throws Exception {
        UniverseRepository universes = mock(UniverseRepository.class);
        AtomicReference<String> ranOn = new AtomicReference<>();
        CountDownLatch ran = new CountDownLatch(1);
        when(universes.findAll()).thenAnswer(inv -> {
            ranOn.set(Thread.currentThread().getName());
            ran.countDown();
            return List.<Universe>of();
        });
        CodeMappingAutoCollector collector = new CodeMappingAutoCollector(universes, mock(SlVersionService.class),
                mock(CodeMappingRepository.class), mock(CodeCollectionRepository.class),
                mock(CodeMappingStatusService.class), mock(CodeMappingCollectionService.class));

        collector.tick();

        assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(ranOn.get()).isEqualTo("code-mapping-auto-collect");
    }
}
