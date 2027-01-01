package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.columnlabel.ColumnHintResolver;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — Code Mapping 캐시 조회({@code load*}) 네 개는 cache hit 일 때 transaction 을 0번 연다. miss 의
 * 빌드만 읽기 전용 transaction 안에서 돈다. 공개 메서드에 transaction 을 달면 NL2SQL 실행마다 hit 몇 번이 저마다
 * connection 을 빌렸다 돌려준다.
 */
class CodeMappingCacheHitTransactionTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long VERSION_ID = 10L;

    @Test
    void cacheHitsOpenNoTransaction_missesBuildInReadOnlyOne() {
        CountingTransactionManager txManager = new CountingTransactionManager();
        LayerVersionRepository layerVersions = mock(LayerVersionRepository.class);
        LayerVersion version = mock(LayerVersion.class);
        when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        when(layerVersions.findById(VERSION_ID)).thenReturn(Optional.of(version));
        CodeMappingRepository codeMappings = mock(CodeMappingRepository.class);
        when(codeMappings.findByVersionIdOrderByColumnHint(VERSION_ID)).thenReturn(List.of());
        ColumnHintResolver columnHintResolver = mock(ColumnHintResolver.class);

        CodeMappingService target = new CodeMappingService(codeMappings, mock(CodeAutoValueStore.class),
                mock(UniverseService.class), layerVersions, mock(SlVersionService.class), columnHintResolver,
                txManager);
        // 운영 bean 처럼 @Transactional 을 해석하는 proxy 를 거친다 — 공개 메서드에 다시 달리면 hit 에서도 센다.
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource()));
        CodeMappingService service = (CodeMappingService) factory.getProxy();

        loadAll(service);
        assertThat(txManager.opened).isNotEmpty().allMatch(TransactionDefinition::isReadOnly);

        txManager.opened.clear();
        loadAll(service);
        assertThat(txManager.opened).isEmpty();
    }

    private static void loadAll(CodeMappingService service) {
        service.loadCodeMappingsByVersion(VERSION_ID);
        service.loadReversedCodeMappingsByVersion(VERSION_ID);
        service.loadRetrieverByVersion(VERSION_ID);
        service.loadCombinedByVersion(VERSION_ID);
    }

    private static final class CountingTransactionManager implements PlatformTransactionManager {
        final List<TransactionDefinition> opened = new ArrayList<>();

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            opened.add(definition);
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
