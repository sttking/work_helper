package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.CodeAutoValueQueryRepository;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.columnlabel.ColumnHintResolver;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 유사도 index 는 무효화 event 가 이미 지운 bundle 로 만들어져 cache 에 남지 않는다. index 를
 * 만드는 요청이 bundle 을 읽은 직후 다른 thread 에서 evict 가 돌아도, 그 뒤의 조회는 event 이후의 값으로 찾는다.
 *
 * Rule: CM-I9
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingRetrieverInvalidationTest {

    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeValueRepository codeValueRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private ColumnHintResolver columnHintResolver;

    private static final Long UNIVERSE_ID = 1L;
    private static final Long VERSION_ID = 10L;
    private static final Long MAPPING_ID = 200L;
    private static final String COLUMN_HINT = "status";

    @Test
    void evictBetweenBundleReadAndIndexBuild_doesNotLeaveStaleIndex() throws Exception {
        LayerVersion version = mock(LayerVersion.class);
        when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(version));
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(VERSION_ID)).thenReturn(List.of(
                CodeMapping.builder().id(MAPPING_ID).columnHint(COLUMN_HINT)
                        .universeId(UNIVERSE_ID).versionId(VERSION_ID).build()));
        // 첫 bundle 은 event 전의 값, 그 뒤는 event 가 commit 한 값.
        when(codeValueRepository.findByCodeMappingIdIn(List.of(MAPPING_ID))).thenReturn(
                List.of(manual("ACTIVE", "01")),
                List.of(manual("PAUSED", "03")));
        when(columnHintResolver.buildAnchorColumns(any())).thenReturn(Set.of(COLUMN_HINT));
        when(columnHintResolver.resolveColumnHintsToColumns(any(), any())).thenCallRealMethod();
        when(columnHintResolver.rekeyByColumn(any(), any())).thenCallRealMethod();

        CodeAutoValueStore store = new CodeAutoValueStore(codeValueRepository,
                mock(CodeCollectionRepository.class), mock(CodeAutoValueRepository.class),
                mock(CodeAutoValueQueryRepository.class), mock(CodeCollectionLog.class));
        CodeMappingService service = spy(new CodeMappingService(codeMappingRepository, store,
                mock(UniverseService.class), layerVersionRepository, mock(SlVersionService.class),
                columnHintResolver, mock(PlatformTransactionManager.class)));

        // 첫 bundle 을 읽은 직후 다른 thread 의 evict 를 끼워 넣는다. evict 가 끝나거나 index slot 에서 막힐
        // 때까지 기다린 뒤 index 빌드로 넘어간다.
        AtomicBoolean fired = new AtomicBoolean();
        Thread[] evict = new Thread[1];
        doAnswer(inv -> {
            Object bundle = inv.callRealMethod();
            if (fired.compareAndSet(false, true)) {
                evict[0] = new Thread(() -> service.clearCache(VERSION_ID));
                evict[0].start();
                awaitDoneOrBlocked(evict[0]);
            }
            return bundle;
        }).when(service).loadCodeMappingsByVersion(VERSION_ID);

        service.loadRetrieverByVersion(VERSION_ID);
        evict[0].join(TimeUnit.SECONDS.toMillis(5));
        assertThat(evict[0].isAlive()).isFalse();

        List<CodeRetriever.SearchResult> found =
                service.loadRetrieverByVersion(VERSION_ID).searchTopN(COLUMN_HINT, "PAUSED", 5);

        assertThat(found).extracting(CodeRetriever.SearchResult::name)
                .contains("PAUSED")
                .doesNotContain("ACTIVE");
    }

    private static void awaitDoneOrBlocked(Thread t) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!EnumSet.of(Thread.State.BLOCKED, Thread.State.TERMINATED).contains(t.getState())
                && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
    }

    private static CodeValue manual(String name, String code) {
        return CodeValue.builder().codeMappingId(MAPPING_ID).name(name).codeValue(code).source("manual").build();
    }
}
