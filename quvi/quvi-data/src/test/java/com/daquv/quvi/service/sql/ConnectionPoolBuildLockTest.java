package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — #3830, 한 DB Source 의 실행 경로 만들기(접속·probe)가 map 잠금 안에서 돌아, 고객 DB 가 응답하지 않는 동안
 * 같은 bin 의 무관한 DB Source 질의와 Sweeper 까지 멈췄다. 잠금을 DB Source 별로 좁히면서 evict 가 만드는 중인 경로를 놓치지 않는지도 함께 본다.
 */
class ConnectionPoolBuildLockTest {

    private static final class FakePool {
        volatile boolean closed;
    }

    // 기본 크기의 ConcurrentHashMap 에서 같은 bin 에 놓이는 두 id.
    private static final long SLOW_ID = 1L;
    private static final long OTHER_ID = 17L;

    private final ConnectionPoolCache<FakePool> cache = new ConnectionPoolCache<>("test", pool -> pool.closed = true);
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void stop() {
        release.countDown();
        threads.shutdownNow();
    }

    private CompletableFuture<FakePool> slowBuildInFlight() throws InterruptedException {
        CompletableFuture<FakePool> slow = CompletableFuture.supplyAsync(() -> cache.get(conn(SLOW_ID), conn -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new FakePool();
        }), threads);
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        return slow;
    }

    private static DbSource conn(long id) {
        return ConnectionFixtures.createConnection(id, DbType.POSTGRESQL);
    }

    @Test
    @DisplayName("한 DB Source 의 경로 만들기가 걸려 있어도 다른 DB Source 의 get·evict 는 기다리지 않는다")
    void slowBuildDoesNotBlockAnotherDbSource() throws Exception {
        CompletableFuture<FakePool> slow = slowBuildInFlight();

        FakePool other = CompletableFuture.supplyAsync(() -> cache.get(conn(OTHER_ID), conn -> new FakePool()), threads)
                .get(5, TimeUnit.SECONDS);
        CompletableFuture.runAsync(() -> cache.evict(OTHER_ID), threads).get(5, TimeUnit.SECONDS);

        assertThat(other.closed).isTrue();
        assertThat(slow).isNotDone();
        release.countDown();
        assertThat(slow.get(5, TimeUnit.SECONDS).closed).isFalse();
    }

    @Test
    @DisplayName("만드는 중에 같은 DB Source 를 evict 하면 다 만든 경로까지 내려, evict 뒤에 남는 경로가 없다")
    void evictDuringBuildLeavesNoPath() throws Exception {
        CompletableFuture<FakePool> slow = slowBuildInFlight();

        CompletableFuture<Void> evicted = CompletableFuture.runAsync(() -> cache.evict(SLOW_ID), threads);
        release.countDown();
        FakePool built = slow.get(5, TimeUnit.SECONDS);
        evicted.get(5, TimeUnit.SECONDS);

        assertThat(built.closed).isTrue();
        assertThat(cache.fingerprints()).doesNotContainKey(SLOW_ID);
    }
}
