package com.daquv.quvi.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: property — 같은 key 로 겹친 호출은 계산을 한 번만 돌리고 모두 그 결과(또는 예외)를 받으며,
 * 끝난 뒤의 호출과 다른 key 는 따로 계산한다.
 */
class SingleFlightTest {

    @Test
    @DisplayName("같은 key 로 겹친 호출 N개는 계산 1회의 결과를 함께 받는다")
    void overlappingCallsShareOneComputation() throws Exception {
        SingleFlight<Long, String> flight = new SingleFlight<>();
        AtomicInteger computes = new AtomicInteger();
        CountDownLatch leaderStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        int callers = 8;
        List<Thread> threads = new CopyOnWriteArrayList<>();
        ExecutorService pool = pool(callers, threads);
        try {
            List<Future<String>> results = new ArrayList<>();
            results.add(pool.submit(() -> flight.run(1L, () -> {
                computes.incrementAndGet();
                leaderStarted.countDown();
                await(release);
                return "counts";
            })));
            assertThat(leaderStarted.await(5, TimeUnit.SECONDS)).isTrue();
            for (int i = 1; i < callers; i++) {
                results.add(pool.submit(() -> flight.run(1L, () -> {
                    computes.incrementAndGet();
                    return "second";
                })));
            }
            awaitParked(threads.subList(1, callers));
            release.countDown();

            for (Future<String> f : results) {
                assertThat(f.get(5, TimeUnit.SECONDS)).isEqualTo("counts");
            }
            assertThat(computes.get()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("계산이 끝난 뒤의 호출은 새로 계산한다 — 결과를 남겨 두지 않는다")
    void completedComputationIsNotCached() {
        SingleFlight<Long, Integer> flight = new SingleFlight<>();
        AtomicInteger computes = new AtomicInteger();

        assertThat(flight.run(1L, computes::incrementAndGet)).isEqualTo(1);
        assertThat(flight.run(1L, computes::incrementAndGet)).isEqualTo(2);
    }

    @Test
    @DisplayName("다른 key 는 서로 기다리지 않고 따로 계산한다")
    void differentKeysComputeIndependently() {
        SingleFlight<Long, String> flight = new SingleFlight<>();

        String outer = flight.run(1L, () -> "v1:" + flight.run(2L, () -> "v2"));

        assertThat(outer).isEqualTo("v1:v2");
    }

    @Test
    @DisplayName("계산이 던진 예외는 기다린 호출자에게도 같은 예외로 가고, 다음 호출은 새로 계산한다")
    void failurePropagatesToWaitersAndIsNotRemembered() throws Exception {
        SingleFlight<Long, String> flight = new SingleFlight<>();
        CountDownLatch leaderStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<Thread> threads = new CopyOnWriteArrayList<>();
        ExecutorService pool = pool(2, threads);
        try {
            Future<String> leader = pool.submit(() -> flight.run(1L, () -> {
                leaderStarted.countDown();
                await(release);
                throw new IllegalStateException("boom");
            }));
            assertThat(leaderStarted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<String> waiter = pool.submit(() -> flight.run(1L, () -> "unexpected"));
            awaitParked(threads.subList(1, 2));
            release.countDown();

            assertThatThrownBy(() -> leader.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> waiter.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(IllegalStateException.class)
                    .hasRootCauseMessage("boom");
        } finally {
            pool.shutdownNow();
        }

        assertThat(flight.run(1L, () -> "fresh")).isEqualTo("fresh");
    }

    // 제출 순서대로 스레드가 하나씩 생기므로 threads 의 0번이 leader, 그 뒤가 기다리는 호출자다.
    private static ExecutorService pool(int size, List<Thread> threads) {
        return Executors.newFixedThreadPool(size, r -> {
            Thread t = new Thread(r);
            threads.add(t);
            return t;
        });
    }

    // 기다리는 호출자는 leader 의 future 에 시간 제한 없이 park 해 WAITING 이 되고, leader 는 시간 제한을 둔
    // latch 대기라 TIMED_WAITING 이다 — 그래서 WAITING 은 putIfAbsent 를 지나 결과를 기다리는 중이라는 뜻이다.
    // 이를 보기 전에 leader 를 풀면 늦은 호출자가 새로 계산해 단언이 깨진다.
    private static void awaitParked(List<Thread> waiters) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        for (Thread t : waiters) {
            while (t.getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertThat(t.getState()).as("waiter %s parked on the leader's result", t.getName())
                    .isEqualTo(Thread.State.WAITING);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
