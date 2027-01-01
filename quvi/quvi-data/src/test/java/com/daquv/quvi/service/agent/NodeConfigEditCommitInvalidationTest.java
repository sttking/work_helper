package com.daquv.quvi.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.sl.VersionWriteGuard;

/**
 * Purpose: invariant — node 배선을 바꾼 쓰기가 끝나면 그 Universe 의 main 실행은 커밋된 배선을 쓴다. 비운 뒤 커밋 전
 * 사이에 다른 트랜잭션이 옛 행으로 채운 캐시도, rollback 된 쓰기를 같은 트랜잭션이 읽어 채운 캐시도 남지 않는다.
 *
 * Rule: PL-I9
 */
class NodeConfigEditCommitInvalidationTest {

    private static final Long UNIVERSE = 3L;
    private static final Long VERSION = 30L;

    private final AtomicReference<String> committed = new AtomicReference<>("old");
    private final AtomicReference<String> pending = new AtomicReference<>();
    // 지금 resolve 하는 쪽에 보이는 행 — 다른 트랜잭션이면 커밋된 것, 쓰는 트랜잭션 안이면 아직 커밋 안 된 것.
    private final AtomicReference<AtomicReference<String>> visible = new AtomicReference<>(committed);
    private final Map<Long, List<AgentStepConfig>> resolveCache = new ConcurrentHashMap<>();
    private NodeConfigResolver resolver;
    private NodeConfigEditService service;

    @BeforeEach
    void setUp() {
        NodeConfigRepository repository = mock(NodeConfigRepository.class);
        when(repository.save(any())).thenAnswer(inv -> {
            NodeConfig config = inv.getArgument(0);
            pending.set(config.getSystemPromptDescription());
            return config;
        });
        // resolve 캐시만 흉내 낸다 — 캐시에 없으면 지금 보이는 행으로 채운다.
        resolver = mock(NodeConfigResolver.class);
        when(resolver.resolve(UNIVERSE)).thenAnswer(inv -> resolveCache.computeIfAbsent(UNIVERSE, k -> List.of(
                AgentStepConfig.builder().nodeType(NodeType.SQL_AGENT)
                        .systemPromptDescription(visible.get().get()).build())));
        doAnswer(inv -> resolveCache.remove(inv.<Long>getArgument(0))).when(resolver).evictCache(any());
        service = new NodeConfigEditService(repository, resolver, mock(VersionWriteGuard.class));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aResolveBetweenSaveAndCommitDoesNotPinTheOldWiring() {
        assertThat(mainSystemPrompt()).isEqualTo("old");

        service.save(UNIVERSE, wiring("new"));
        // 다른 트랜잭션의 resolve — 커밋 전이라 옛 행이 캐시에 다시 들어간다.
        assertThat(mainSystemPrompt()).isEqualTo("old");

        finish(TransactionSynchronization.STATUS_COMMITTED);

        assertThat(mainSystemPrompt()).as("커밋 뒤 main 실행은 새 배선").isEqualTo("new");
    }

    @Test
    void aRolledBackSaveLeavesNoUncommittedWiringInTheCache() {
        assertThat(mainSystemPrompt()).isEqualTo("old");

        service.save(UNIVERSE, wiring("new"));
        // 같은 트랜잭션 안의 resolve 는 아직 커밋 안 된 행을 본다.
        visible.set(pending);
        assertThat(mainSystemPrompt()).isEqualTo("new");
        visible.set(committed);

        finish(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(mainSystemPrompt()).as("rollback 뒤에는 커밋된 배선").isEqualTo("old");
    }

    private String mainSystemPrompt() {
        return resolver.resolve(UNIVERSE).get(0).getSystemPromptDescription();
    }

    private void finish(int status) {
        if (status == TransactionSynchronization.STATUS_COMMITTED) committed.set(pending.get());
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        for (TransactionSynchronization s : synchronizations) {
            s.afterCompletion(status);
        }
    }

    private static NodeConfig wiring(String systemPrompt) {
        return NodeConfig.builder().universeId(UNIVERSE).versionId(VERSION).nodeType(NodeType.SQL_AGENT)
                .systemPromptDescription(systemPrompt).build();
    }
}
