package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.TestDatabases;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: incident — 항목마다 울타리 칸을 나눠 쓰던 때(칸 64개), 이미 기록이 있는 서로 다른 항목들을 한 트랜잭션에서 남기는
 * 두 호출이 칸을 반대 순서로 잡아 서로 기다리다 한쪽 저장이 실패했다. 이미 기록이 있는 항목은 자기 행의 락으로만 서야 한다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 커밋된 값과 실제 행 락이 있어야 재현된다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class RecordingSeveralItemsInOppositeOrderTest extends BaseIntegrationTest {

    // CheckpointVersionService 의 울타리 칸 수 — 같은 칸에 놓이는 key 를 고르는 데만 쓴다.
    private static final int FENCES = 64;

    @Autowired private CheckpointVersionService versions;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void itemsThatAlreadyHaveRecordsDoNotQueueOnEachOtherThroughSharedSlots() throws Exception {
        String run = UUID.randomUUID().toString();
        List<VersionItem> slotOne = itemsInOneSlot(run, 0);
        List<VersionItem> slotTwo = itemsInOneSlot(run, 1);
        for (VersionItem item : concat(slotOne, slotTwo)) {
            versions.record(item, Map.of("roles", List.of("A")), Map.of("roles", List.of("B")));
        }

        CountDownLatch firstOfFirst = new CountDownLatch(1);
        CountDownLatch firstOfSecond = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> a = pool.submit(() -> tx.executeWithoutResult(s ->
                    changeInOrder(slotOne.get(0), slotTwo.get(0), firstOfFirst, firstOfSecond)));
            Future<?> b = pool.submit(() -> tx.executeWithoutResult(s ->
                    changeInOrder(slotTwo.get(1), slotOne.get(1), firstOfSecond, firstOfFirst)));
            assertThatCode(() -> a.get(60, TimeUnit.SECONDS)).doesNotThrowAnyException();
            assertThatCode(() -> b.get(60, TimeUnit.SECONDS)).doesNotThrowAnyException();
        } finally {
            pool.shutdownNow();
        }
    }

    /** 첫 항목을 남기고 상대도 첫 항목을 남길 때까지 기다린 뒤 둘째 항목을 남긴다. */
    private void changeInOrder(VersionItem first, VersionItem second, CountDownLatch mine, CountDownLatch theirs) {
        versions.record(first, Map.of("roles", List.of("B")), Map.of("roles", List.of("C")));
        mine.countDown();
        try {
            theirs.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        versions.record(second, Map.of("roles", List.of("B")), Map.of("roles", List.of("C")));
    }

    private static List<VersionItem> itemsInOneSlot(String run, int slot) {
        List<VersionItem> found = new ArrayList<>();
        for (int i = 0; found.size() < 2; i++) {
            String key = "tool:opposite-" + run + "-" + i;
            if (Math.floorMod(key.hashCode(), FENCES) == slot) {
                found.add(VersionItem.of(VersionItemKind.TOOL_POLICY, key, key));
            }
        }
        return found;
    }

    private static List<VersionItem> concat(List<VersionItem> a, List<VersionItem> b) {
        List<VersionItem> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }
}
