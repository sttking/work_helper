package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — main 배선 캐시에는 커밋된 resolve 만 든다. 쓰는 트랜잭션 안의 resolve 는 rollback 되면 캐시에
 * 남지 않고, resolve 와 커밋 사이에 evict 가 지나가면 그 전에 읽은 배선도 남지 않는다. 한 Universe 의 resolve 가 DB 를
 * 기다리는 동안에도 다른 Universe 의 resolve 는 기다리지 않는다.
 *
 * Rule: PL-I9
 */
class NodeConfigCacheHoldsOnlyCommittedResolvesTest {

    private static final Long UNIVERSE = 1L;
    private static final Long MAIN = 10L;
    // "u25:250" 은 "u1:10" 과 ConcurrentHashMap 의 같은 bin 에 든다 — map 의 compute 안에서 풀면 서로 막히는 짝이다.
    private static final Long OTHER_UNIVERSE = 25L;
    private static final Long OTHER_MAIN = 250L;

    private final NodeConfigRepository nodeConfigRepository = mock(NodeConfigRepository.class);
    private final LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
    private final DefaultNodeConfigSeeder seeder = mock(DefaultNodeConfigSeeder.class);
    private final ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
    // 지금 커밋돼 보이는 SQL_AGENT 의 system prompt — version 별.
    private final Map<Long, String> stored = new ConcurrentHashMap<>();
    private NodeConfigResolver resolver;

    @BeforeEach
    void setUp() {
        when(versionResolver.mainOf(UNIVERSE)).thenReturn(MAIN);
        when(versionResolver.mainOf(OTHER_UNIVERSE)).thenReturn(OTHER_MAIN);
        LayerVersion active = mock(LayerVersion.class);
        when(active.getStatus()).thenReturn(LayerVersionStatus.ACTIVE);
        when(layerVersionRepository.findById(anyLong())).thenReturn(Optional.of(active));
        stored.put(MAIN, "old");
        stored.put(OTHER_MAIN, "other");
        when(nodeConfigRepository.findByVersionId(anyLong()))
                .thenAnswer(inv -> List.of(row(inv.getArgument(0), stored.get(inv.<Long>getArgument(0)))));
        when(seeder.buildDefault(anyLong(), any(), anyLong(), any(), any())).thenAnswer(inv -> NodeConfig.builder()
                .universeId(inv.getArgument(0)).nodeType(inv.getArgument(1)).versionId(inv.getArgument(2)).build());
        resolver = new NodeConfigResolver(
                nodeConfigRepository, layerVersionRepository, seeder, mock(PromptService.class),
                mock(ToolService.class), mock(ResponseFormatService.class), mock(McpToolService.class),
                versionResolver, mock(WiringVersioning.class), mock(ToolTuningService.class), new NativeToolDefaults());
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aCommittedResolveIsServedFromTheCache() {
        TransactionSynchronizationManager.initSynchronization();
        assertThat(systemPrompt(UNIVERSE)).isEqualTo("old");
        finish(TransactionSynchronization.STATUS_COMMITTED);

        stored.put(MAIN, "new");

        assertThat(systemPrompt(UNIVERSE)).as("evict 전까지는 캐시된 배선").isEqualTo("old");
    }

    @Test
    void aRolledBackResolveLeavesNothingInTheCache() {
        TransactionSynchronizationManager.initSynchronization();
        assertThat(systemPrompt(UNIVERSE)).isEqualTo("old");
        finish(TransactionSynchronization.STATUS_ROLLED_BACK);

        stored.put(MAIN, "new");

        assertThat(systemPrompt(UNIVERSE)).as("rollback 된 resolve 는 캐시에 남지 않는다").isEqualTo("new");
    }

    @Test
    void anEvictionBetweenResolveAndCommitKeepsTheEarlierReadOut() {
        TransactionSynchronizationManager.initSynchronization();
        assertThat(systemPrompt(UNIVERSE)).isEqualTo("old");
        // 다른 트랜잭션이 배선을 고쳐 커밋하고 비운다 — 이 resolve 의 커밋보다 먼저.
        stored.put(MAIN, "new");
        resolver.evictCache(UNIVERSE);
        finish(TransactionSynchronization.STATUS_COMMITTED);

        assertThat(systemPrompt(UNIVERSE)).as("evict 뒤에는 커밋된 배선").isEqualTo("new");
    }

    @Test
    void aResolveWaitingOnTheDbDoesNotHoldUpAnotherUniverse() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(nodeConfigRepository.findByVersionId(MAIN)).thenAnswer(inv -> {
            inside.countDown();
            release.await();
            return List.of(row(MAIN, "old"));
        });
        CompletableFuture<String> slow = CompletableFuture.supplyAsync(() -> systemPrompt(UNIVERSE));
        try {
            assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<String> other = CompletableFuture.supplyAsync(() -> systemPrompt(OTHER_UNIVERSE));

            assertThat(other.get(10, TimeUnit.SECONDS)).isEqualTo("other");
        } finally {
            release.countDown();
        }
        assertThat(slow.get(10, TimeUnit.SECONDS)).isEqualTo("old");
    }

    private String systemPrompt(Long universeId) {
        return resolver.resolve(universeId).stream()
                .filter(s -> s.getNodeType() == NodeType.SQL_AGENT)
                .findFirst().orElseThrow()
                .getSystemPromptDescription();
    }

    private static void finish(int status) {
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        for (TransactionSynchronization s : synchronizations) {
            if (status == TransactionSynchronization.STATUS_COMMITTED) {
                s.afterCommit();
            }
            s.afterCompletion(status);
        }
    }

    private static NodeConfig row(Long versionId, String systemPrompt) {
        return NodeConfig.builder()
                .universeId(versionId.equals(MAIN) ? UNIVERSE : OTHER_UNIVERSE)
                .versionId(versionId)
                .nodeType(NodeType.SQL_AGENT)
                .contextName(NodeType.SQL_AGENT.getDefaultContextName())
                .systemPromptDescription(systemPrompt)
                .build();
    }
}
