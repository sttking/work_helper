package com.daquv.quvi.service.agent;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 같은 version 의 서로 다른 이름에 agentTypes 를 동시에 적어도 둘 다 남는다. 한 version·종류의
 * 값이 JSON 하나라, 한쪽이 다른 쪽의 커밋 전 사본을 읽어 다시 적으면 먼저 쓴 이름이 사라져 universal 로 읽힌다 — 운영자가
 * 뺀 pipeline 에 그 prompt 가 아무 오류 없이 다시 실린다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 덮어쓰기는 커밋된 값과 실제 행 락이 있어야 재현된다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ContextScopeConcurrentWritersTest extends BaseIntegrationTest {

    @Autowired private ContextScopeService scopes;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long versionId;

    @BeforeEach
    void createVersion() {
        versionId = layerVersionRepository.save(LayerVersion.builder()
                .universeId(1L).version(1).branchName("scope-writers")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build()).getVersionId();
    }

    @AfterEach
    void removeVersion() {
        scopes.deleteScope(versionId);
        layerVersionRepository.deleteById(versionId);
    }

    @Test
    void twoNamesWrittenAtOnceBothLand_whenTheVersionHasAValue() throws Exception {
        scopes.set(ContextScopeKind.PROMPT, versionId, "earlier", List.of(AgentType.NL2SQL));

        overlapping(() -> scopes.set(ContextScopeKind.PROMPT, versionId, "first", List.of(AgentType.BOT)),
                () -> scopes.set(ContextScopeKind.PROMPT, versionId, "second", List.of(AgentType.NL2SQL)));

        assertThat(scopes.names(ContextScopeKind.PROMPT, versionId))
                .containsOnlyKeys("earlier", "first", "second");
    }

    @Test
    void twoNamesWrittenAtOnceBothLand_whenTheVersionHasNoValueYet() throws Exception {
        overlapping(() -> scopes.set(ContextScopeKind.CUSTOM_CONTEXT, versionId, "first", List.of(AgentType.BOT)),
                () -> scopes.seedIfAbsent(ContextScopeKind.CUSTOM_CONTEXT, versionId, "second",
                        List.of(AgentType.NL2SQL)));
        overlapping(() -> scopes.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, "first", List.of("a")),
                () -> scopes.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, "second", List.of("b")));

        assertThat(scopes.names(ContextScopeKind.CUSTOM_CONTEXT, versionId)).containsOnlyKeys("first", "second");
        assertThat(scopes.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId)).containsOnlyKeys("first", "second");
    }

    /** {@code first} 가 적은 뒤 커밋하기 전에 {@code second} 가 시작한다. */
    private void overlapping(Runnable first, Runnable second) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch firstWrote = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> a = pool.submit(() -> tx.executeWithoutResult(s -> {
                first.run();
                firstWrote.countDown();
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            Future<?> b = pool.submit(() -> {
                firstWrote.await(10, TimeUnit.SECONDS);
                tx.executeWithoutResult(s -> second.run());
                return null;
            });
            a.get(30, TimeUnit.SECONDS);
            b.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
