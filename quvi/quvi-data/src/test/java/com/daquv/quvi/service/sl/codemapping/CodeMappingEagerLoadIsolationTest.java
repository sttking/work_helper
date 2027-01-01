package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.columnlabel.ColumnHintResolver;
import com.daquv.quvi.service.universe.UniverseService;
import org.h2.Driver;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.MatchAlwaysTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 (#2551): 기동 시 Code Mapping 미리 읽기가 모든 Universe 를 한 transaction 에 묶어,
 * 한 Universe 의 실패가 그 transaction 을 rollback-only 로 만들고 끝의 commit 이 {@code UnexpectedRollbackException}
 * 으로 기동을 멈출 수 있었다. 한 Universe 의 실패는 그 Universe 에서 끝나고 나머지는 읽혀야 한다.
 *
 * <p>Spring context 없이 실제 transaction 의미를 재현한다 — service 와 repository 를 {@link TransactionInterceptor}
 * proxy 로 감싸고, rollback-only 표시를 실제로 다루는 {@link DataSourceTransactionManager}(H2 in-memory)를 쓴다.
 *
 * Rule: CM-A14
 */
class CodeMappingEagerLoadIsolationTest {

    private static final long FAILING_UNIVERSE = 1L;
    private static final long HEALTHY_UNIVERSE = 2L;
    private static final long FAILING_VERSION = 10L;
    private static final long HEALTHY_VERSION = 20L;

    @Test
    void oneFailingUniverseDoesNotStopTheRunOrTheOthers() {
        PlatformTransactionManager txManager = new DataSourceTransactionManager(
                new SimpleDriverDataSource(new Driver(), "jdbc:h2:mem:code-mapping-eager-load;DB_CLOSE_DELAY=-1"));

        UniverseService universeService = mock(UniverseService.class);
        Universe failing = universe(FAILING_UNIVERSE);
        Universe healthy = universe(HEALTHY_UNIVERSE);
        when(universeService.listAll()).thenReturn(List.of(failing, healthy));

        SlVersionService slVersionService = mock(SlVersionService.class);
        LayerVersion failingMain = version(FAILING_VERSION, FAILING_UNIVERSE);
        LayerVersion healthyMain = version(HEALTHY_VERSION, HEALTHY_UNIVERSE);
        when(slVersionService.findMainVersionForUniverse(FAILING_UNIVERSE)).thenReturn(Optional.of(failingMain));
        when(slVersionService.findMainVersionForUniverse(HEALTHY_UNIVERSE)).thenReturn(Optional.of(healthyMain));

        // Spring Data repository 처럼 호출마다 transaction 에 참여한다 — 참여 중 실패는 바깥 transaction 을 rollback-only 로 만든다.
        LayerVersionRepository layerVersions = mock(LayerVersionRepository.class);
        when(layerVersions.findById(FAILING_VERSION)).thenThrow(new IllegalStateException("version 조회 실패"));
        when(layerVersions.findById(HEALTHY_VERSION)).thenReturn(Optional.of(healthyMain));
        CodeMappingRepository codeMappings = mock(CodeMappingRepository.class);
        when(codeMappings.findByVersionIdOrderByColumnHint(HEALTHY_VERSION)).thenReturn(List.of());

        CodeMappingService target = new CodeMappingService(
                transactional(codeMappings, CodeMappingRepository.class, txManager),
                mock(CodeAutoValueStore.class),
                universeService,
                transactional(layerVersions, LayerVersionRepository.class, txManager),
                slVersionService,
                mock(ColumnHintResolver.class),
                txManager);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource()));
        CodeMappingService service = (CodeMappingService) factory.getProxy();

        assertThatCode(service::eagerLoadAll).doesNotThrowAnyException();

        // 건강한 Universe 의 main version 은 미리 읽혔다 — 이후 조회는 cache 에서 나와 repository 를 다시 부르지 않는다.
        when(layerVersions.findById(HEALTHY_VERSION)).thenThrow(new IllegalStateException("cache 를 거치지 않았다"));
        assertThat(service.loadCodeMappingsByVersion(HEALTHY_VERSION)).isEmpty();
    }

    private static Universe universe(long id) {
        Universe universe = mock(Universe.class);
        when(universe.getUniverseId()).thenReturn(id);
        return universe;
    }

    private static LayerVersion version(long versionId, long universeId) {
        LayerVersion version = mock(LayerVersion.class);
        when(version.getVersionId()).thenReturn(versionId);
        when(version.getUniverseId()).thenReturn(universeId);
        return version;
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T target, Class<T> type, PlatformTransactionManager txManager) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.addInterface(type);
        factory.addAdvice(new TransactionInterceptor(txManager, new MatchAlwaysTransactionAttributeSource()));
        return (T) factory.getProxy();
    }
}
