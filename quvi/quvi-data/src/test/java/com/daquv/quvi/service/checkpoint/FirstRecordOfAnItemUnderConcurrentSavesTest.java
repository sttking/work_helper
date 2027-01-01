package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Op;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기록된 적 없는 항목을 두 저장이 동시에 처음 바꿔도 둘 다 저장되고, 출처 모르는 직전 모습은 한 건만
 * 선다. 그 항목에는 아직 잠글 행이 없어, 행 락에 기대면 두 쓰기가 같은 마지막 건 표시를 넣다 기본키 충돌로 운영자의 저장을
 * 실패시키고 직전 모습을 두 건 남긴다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 커밋된 값과 실제 행 락이 있어야 재현된다.
 *
 * Rule: RV-C5
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class FirstRecordOfAnItemUnderConcurrentSavesTest extends BaseIntegrationTest {

    @Autowired private CheckpointVersionService versions;
    @Autowired private PlatformTransactionManager transactionManager;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void twoFirstChangesOfOneItemBothSaveAndLeaveOneBaseline() throws Exception {
        String key = "tool:first-record-" + UUID.randomUUID();
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, key, key);
        Map<String, Object> before = Map.of("roles", List.of("A"));

        overlapping(() -> versions.record(item, before, Map.of("roles", List.of("B"))),
                () -> versions.record(item, before, Map.of("roles", List.of("C"))));

        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        List<EntryView> rows = versions.list(VersionChain.RESOURCES,
                new CheckpointVersionService.Filter(null, key, null, null, null), 0, 200).items();
        assertThat(rows).extracting(r -> r.entry().op()).containsExactlyInAnyOrder(Op.BASELINE, Op.UPDATE, Op.UPDATE);
        assertThat(versions.latest(VersionChain.RESOURCES, key)).map(e -> e.after().get("roles"))
                .contains(List.of("C"));
    }

    /** {@code first} 가 남긴 뒤 커밋하기 전에 {@code second} 가 시작한다. */
    private void overlapping(Runnable first, Runnable second) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch firstWrote = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> a = pool.submit(() -> tx.executeWithoutResult(s -> {
                first.run();
                firstWrote.countDown();
                try {
                    Thread.sleep(300);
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
