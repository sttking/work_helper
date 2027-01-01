package com.daquv.quvi.service.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.LeaseRepository;
import com.daquv.quvi.repository.SchedulerLockRepository;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 한 lease 키를 쥔 소유자(instance id + boot id)는 언제나 하나다. 여럿이 같은 순간 잡아도 하나만 이기고, 만료된
 * lease 는 다른 소유자가 이어받으며 그 뒤 옛 소유자는 늘리지도 놓지도 못한다. 옮기는 동안에는 옛 lock table 의 lease 를 쥔 옛
 * 인스턴스와도 서로를 막는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 겹침은 커밋된 행과 실제 행 lock 이 있어야 재현된다. 롤백을 끈 DB 를 다른 클래스와 함께 쓰므로 키는
 * 테스트마다 새로 짓는다.
 *
 * Rule: DEP-D17, DEP-A4
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ALeaseHasOneHolderTest extends BaseIntegrationTest {

    private static final int CONTENDERS = 8;
    // 옛 sentinel 행 — 기동이 심는 id(1~16)와 겹치지 않게.
    private static final long LEGACY_LOCK_ID = 990_701L;

    @Autowired private LeaseService leases;
    @Autowired private LeaseRepository leaseRepository;
    @Autowired private SchedulerLockService schedulerLocks;
    @Autowired private SchedulerLockRepository legacyRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager em;

    private final String key = "lease-test-" + UUID.randomUUID().toString().substring(0, 8);
    private final LeaseService.Owner a = new LeaseService.Owner("quvi-a", UUID.randomUUID().toString());
    private final LeaseService.Owner b = new LeaseService.Owner("quvi-b", UUID.randomUUID().toString());

    @AfterEach
    void clear() {
        leaseRepository.deleteById(key);
        legacyRepository.findById(LEGACY_LOCK_ID).ifPresent(legacyRepository::delete);
    }

    @Test
    void contendersForOneFreeKeyLeaveExactlyOneHolder() throws Exception {
        CyclicBarrier together = new CyclicBarrier(CONTENDERS);
        ExecutorService pool = Executors.newFixedThreadPool(CONTENDERS);
        List<Boolean> won = new ArrayList<>();
        try {
            List<Future<Boolean>> calls = new ArrayList<>();
            for (int i = 0; i < CONTENDERS; i++) {
                LeaseService.Owner owner = new LeaseService.Owner("quvi-" + i, UUID.randomUUID().toString());
                calls.add(pool.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    return leases.tryAcquire(key, owner, 60);
                }));
            }
            for (Future<Boolean> call : calls) {
                won.add(call.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(won).containsOnlyOnce(true);
    }

    @Test
    void aHeldLeaseRefusesEvenItsOwnerAndAReleasedOneIsFreeAgain() {
        assertThat(leases.isHeld(key)).isFalse();
        assertThat(leases.tryAcquire(key, a, 60)).isTrue();
        assertThat(leases.isHeld(key)).isTrue();
        assertThat(leases.isHeldBy(key, a)).isTrue();
        assertThat(leases.isHeldBy(key, b)).isFalse();
        assertThat(leases.tryAcquire(key, b, 60)).isFalse();
        assertThat(leases.tryAcquire(key, a, 60)).isFalse();

        leases.release(key, b);
        assertThat(leases.tryAcquire(key, b, 60)).as("someone else's release leaves the lease held").isFalse();

        leases.release(key, a);
        assertThat(leases.isHeld(key)).isFalse();
        assertThat(leases.tryAcquire(key, b, 60)).isTrue();
    }

    @Test
    void anExpiredLeaseIsTakenOverAndItsFormerOwnerCanNeitherRenewNorRelease() {
        assertThat(leases.tryAcquire(key, a, 60)).isTrue();
        expire(key);

        assertThat(leases.isHeldBy(key, a)).as("an expired lease is held by no one").isFalse();
        assertThat(leases.tryAcquire(key, b, 60)).isTrue();
        assertThat(leases.isHeldBy(key, a)).isFalse();
        assertThat(leases.isHeldBy(key, b)).isTrue();
        assertThat(leases.tryRenew(key, a, 60)).isFalse();
        leases.release(key, a);
        assertThat(leases.tryRenew(key, b, 60)).isTrue();
    }

    @Test
    void theSameInstanceIdFromAnotherProcessIsAnotherOwner() {
        LeaseService.Owner twin = new LeaseService.Owner(a.instanceId(), UUID.randomUUID().toString());
        assertThat(leases.tryAcquire(key, a, 60)).isTrue();

        assertThat(leases.isHeldBy(key, twin)).isFalse();
        assertThat(leases.tryRenew(key, twin, 60)).isFalse();
        assertThat(leases.tryAcquire(key, twin, 60)).isFalse();
    }

    @Test
    void aFenceOnAKeyUsedForTheFirstTimeStillMakesTheSecondCallerWait() throws Exception {
        String fenceKey = key + "-first";
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch firstHolds = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
                leases.fence(fenceKey);
                firstHolds.countDown();
                sleep(500);
                order.add("first-done");
            }));
            assertThat(firstHolds.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> second = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
                leases.fence(fenceKey);
                order.add("second-in");
            }));
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            leaseRepository.deleteById(fenceKey);
        }

        assertThat(order).containsExactly("first-done", "second-in");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void sweepRemovesOnlyLeasesLongPastExpiry() {
        String fenceKey = key + "-f";
        assertThat(leases.tryAcquire(key, a, 60)).isTrue();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> leases.fence(fenceKey));

        leases.sweep();
        assertThat(leaseRepository.existsById(key)).isTrue();

        expire(key, 7200);
        leases.sweep();
        assertThat(leaseRepository.existsById(key)).isFalse();
        assertThat(leaseRepository.existsById(fenceKey)).as("a fence row carries no expiry").isTrue();
        leaseRepository.deleteById(fenceKey);
    }

    @Test
    void whileMovingALeaseHeldInTheOldTableByAnOldInstanceKeepsNewInstancesOut() {
        String name = key;
        legacyRepository.insertSentinel(LEGACY_LOCK_ID, name);
        SchedulerLock old = legacyRepository.findById(LEGACY_LOCK_ID).orElseThrow();
        old.setOwnerInstance("quvi-old");
        old.setLeasedUntil(LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusMinutes(5));
        legacyRepository.save(old);

        assertThat(schedulerLocks.tryAcquire(name, "quvi-new", 60)).isFalse();
        assertThat(leaseRepository.existsById(name)).as("the new lease is let go when the old one is held").isFalse();

        old.setLeasedUntil(null);
        old.setOwnerInstance(null);
        legacyRepository.save(old);
        assertThat(schedulerLocks.tryAcquire(name, "quvi-new", 60)).isTrue();
        SchedulerLock taken = legacyRepository.findById(LEGACY_LOCK_ID).orElseThrow();
        assertThat(taken.getOwnerInstance()).as("an old instance with the same id does not read it as its own")
                .isNotEqualTo("quvi-new").endsWith("/quvi-new");
        assertThat(leaseRepository.existsById(name)).isTrue();

        schedulerLocks.release(name, "quvi-new");
        assertThat(legacyRepository.findById(LEGACY_LOCK_ID).orElseThrow().getOwnerInstance()).isNull();
        assertThat(leaseRepository.existsById(name)).isFalse();
    }

    @Test
    void whileMovingALeaseRefusedByTheNewTableLeavesNothingTakenInTheOldOne() {
        legacyRepository.insertSentinel(LEGACY_LOCK_ID, key);
        assertThat(leases.tryAcquire(key, a, 60)).isTrue();

        assertThat(schedulerLocks.tryAcquire(key, "quvi-new", 60)).isFalse();

        SchedulerLock old = legacyRepository.findById(LEGACY_LOCK_ID).orElseThrow();
        assertThat(old.getOwnerInstance()).as("the old row is given back when the new table refuses").isNull();
        assertThat(old.getLeasedUntil()).isNull();
    }

    private void expire(String leaseKey) {
        expire(leaseKey, 5);
    }

    // 판정과 같은 DB 시각으로 늦춘다 — JVM 존과 Hibernate 의 존 변환에 흔들리지 않는다.
    private void expire(String leaseKey, long secondsAgo) {
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> em
                .createQuery("UPDATE Lease l SET l.leasedUntil = current_timestamp - (:s) second WHERE l.leaseKey = :k")
                .setParameter("s", secondsAgo)
                .setParameter("k", leaseKey)
                .executeUpdate());
    }
}
