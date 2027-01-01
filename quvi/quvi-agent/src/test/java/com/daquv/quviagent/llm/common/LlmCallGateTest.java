package com.daquv.quviagent.llm.common;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 동시에 provider 로 나가는 호출 수는 상한을 넘지 않고, 넘는 호출은 실패하지 않고 기다렸다가 모두
 * 끝난다. 상한 0 은 제한 없음이다. 상한은 재기동 없이 바뀌고, 바뀌기 전에 나간 호출의 자리도 바른 수로 돌아온다.
 *
 * Rule: LLM-I14, LLM-I15
 */
class LlmCallGateTest {

    @Test
    @Timeout(30)
    @DisplayName("동시에 들어간 수는 상한을 넘지 않고, 초과분은 전부 결국 처리된다")
    void neverExceedsTheLimitAndEveryCallFinishes() throws Exception {
        int limit = 3;
        int callers = 24;
        LlmCallGate gate = new LlmCallGate(limit);
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        AtomicInteger finished = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                futures.add(pool.submit(() -> {
                    try (LlmCallGate.Permit ignored = gate.enter()) {
                        peak.accumulateAndGet(inside.incrementAndGet(), Math::max);
                        Thread.sleep(15);
                        inside.decrementAndGet();
                        finished.incrementAndGet();
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(peak.get()).isLessThanOrEqualTo(limit);
        assertThat(finished.get()).isEqualTo(callers);
    }

    @Test
    @Timeout(10)
    @DisplayName("상한 0 은 제한 없음 — 몇 개가 동시에 들어가도 막히지 않는다")
    void zeroMeansUnlimited() throws Exception {
        LlmCallGate gate = new LlmCallGate(0);
        List<LlmCallGate.Permit> held = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            held.add(gate.enter());
        }
        held.forEach(LlmCallGate.Permit::close);
        assertThat(gate.limit()).isZero();
    }

    @Test
    @Timeout(10)
    @DisplayName("자리를 두 번 돌려줘도 한 번만 돌아온다")
    void closingTwiceReleasesOnce() throws Exception {
        LlmCallGate gate = new LlmCallGate(1);
        LlmCallGate.Permit permit = gate.enter();
        permit.close();
        permit.close();

        LlmCallGate.Permit first = gate.enter();
        CountDownLatch secondEntered = new CountDownLatch(1);
        Thread second = new Thread(() -> {
            try (LlmCallGate.Permit ignored = gate.enter()) {
                secondEntered.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        second.start();

        assertThat(secondEntered.await(300, TimeUnit.MILLISECONDS)).as("상한 1 인데 두 번째가 들어왔다").isFalse();
        first.close();
        assertThat(secondEntered.await(5, TimeUnit.SECONDS)).isTrue();
        second.join();
    }

    @Test
    @Timeout(10)
    @DisplayName("기다리는 중 인터럽트되면 대기를 끊는다 — 취소가 줄 선 호출을 붙들고 있지 않는다")
    void interruptEndsTheWait() throws Exception {
        LlmCallGate gate = new LlmCallGate(1);
        LlmCallGate.Permit held = gate.enter();
        try {
            Thread.currentThread().interrupt();
            assertThatThrownBy(gate::enter).isInstanceOf(InterruptedException.class);
        } finally {
            Thread.interrupted();
            held.close();
        }
    }

    @Test
    @Timeout(10)
    @DisplayName("상한을 올리면 기다리던 호출이 재기동 없이 바로 들어간다")
    void raisingTheLimitAdmitsWaiters() throws Exception {
        AtomicInteger limit = new AtomicInteger(1);
        LlmCallGate gate = new LlmCallGate(limit::get);
        LlmCallGate.Permit first = gate.enter();

        CountDownLatch secondEntered = new CountDownLatch(1);
        Thread second = new Thread(() -> {
            try (LlmCallGate.Permit ignored = gate.enter()) {
                secondEntered.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        second.start();
        assertThat(secondEntered.await(300, TimeUnit.MILLISECONDS)).isFalse();

        // 기다리는 호출은 이미 상한을 읽었다 — 새 상한은 다음에 들어오는 호출이 읽어 자리를 늘린다(셋: 첫째·둘째·셋째)
        limit.set(3);
        try (LlmCallGate.Permit third = gate.enter()) {
            assertThat(gate.limit()).isEqualTo(3);
            assertThat(secondEntered.await(5, TimeUnit.SECONDS)).isTrue();
        }
        first.close();
        second.join();
    }

    @Test
    @Timeout(10)
    @DisplayName("상한을 내리면 나가 있는 호출은 끝까지 가고, 새 호출은 나간 수가 새 상한 아래로 내려올 때까지 기다린다")
    void loweringTheLimitWaitsForCallsInFlight() throws Exception {
        AtomicInteger limit = new AtomicInteger(3);
        LlmCallGate gate = new LlmCallGate(limit::get);
        List<LlmCallGate.Permit> inFlight = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            inFlight.add(gate.enter());
        }

        limit.set(1);
        CountDownLatch entered = new CountDownLatch(1);
        Thread next = new Thread(() -> {
            try (LlmCallGate.Permit ignored = gate.enter()) {
                entered.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        next.start();

        // 셋이 나가 있고 상한이 1 이다 — 둘을 돌려줘도 아직 하나가 나가 있어 못 들어간다
        inFlight.get(0).close();
        inFlight.get(1).close();
        assertThat(entered.await(300, TimeUnit.MILLISECONDS)).isFalse();
        inFlight.get(2).close();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        next.join();
        assertThat(gate.limit()).isEqualTo(1);
    }

    @Test
    @Timeout(10)
    @DisplayName("제한 없음과 상한 사이를 오가도 이미 나간 호출이 새 상한에 세인다")
    void switchingToAndFromUnlimitedKeepsCount() throws Exception {
        AtomicInteger limit = new AtomicInteger(0);
        LlmCallGate gate = new LlmCallGate(limit::get);
        List<LlmCallGate.Permit> held = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            held.add(gate.enter());
        }

        limit.set(5);
        AtomicReference<LlmCallGate.Permit> sixth = new AtomicReference<>();
        Thread waiter = new Thread(() -> {
            try {
                sixth.set(gate.enter());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        waiter.start();
        waiter.join(300);
        assertThat(sixth.get()).as("다섯이 나가 있는데 상한 5 에서 여섯째가 들어왔다").isNull();

        limit.set(0);
        try (LlmCallGate.Permit ignored = gate.enter()) {
            waiter.join(5_000);
            assertThat(sixth.get()).isNotNull();
        }
        sixth.get().close();
        held.forEach(LlmCallGate.Permit::close);
    }
}
