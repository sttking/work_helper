package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.TestDatabases;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-10-29 (#2551): Tool Policy 저장이 커밋 전에 캐시를 갈아 끼워, rollback 된 정책이 30초 동안
 * {@code check} 에 쓰이고 커밋 전에 다른 스레드가 확정되지 않은 정책으로 판정했다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 커밋·rollback 과 다른 스레드의 판정이 실제로 갈려야 재현된다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ToolPolicyCacheFollowsCommitIncidentTest extends BaseIntegrationTest {

    @Autowired private ToolPolicyService toolPolicy;
    @Autowired private PlatformTransactionManager transactionManager;

    private final String tool = "ToolPolicyCacheProbe" + UUID.randomUUID().toString().substring(0, 8);

    // 정책이 걸린 tool 은 행위자를 모르면 막힌다 — 정책이 판정에 쓰였는지를 사용자 행 없이 가른다.
    private final ToolPolicyService.Policy adminsOnly =
            new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(), null);

    @AfterEach
    void clear() {
        toolPolicy.remove(tool);
    }

    @Test
    void aRolledBackSaveIsNotEnforced() {
        assertThat(toolPolicy.check(null, tool).allowed()).isTrue();

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            toolPolicy.put(tool, adminsOnly);
            throw new IllegalStateException("저장 뒤 같은 트랜잭션의 다른 단계가 실패");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(toolPolicy.check(null, tool).allowed()).isTrue();
    }

    @Test
    void anUncommittedSaveIsNotSeenByOtherThreads_andACommittedOneIsSeenAtOnce() throws Exception {
        assertThat(toolPolicy.check(null, tool).allowed()).isTrue();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            toolPolicy.put(tool, adminsOnly);
            boolean otherThreadAllowed = CompletableFuture.supplyAsync(() -> toolPolicy.check(null, tool).allowed())
                    .orTimeout(30, TimeUnit.SECONDS).join();
            assertThat(otherThreadAllowed).isTrue();
        });

        assertThat(toolPolicy.check(null, tool).allowed()).isFalse();
    }
}
