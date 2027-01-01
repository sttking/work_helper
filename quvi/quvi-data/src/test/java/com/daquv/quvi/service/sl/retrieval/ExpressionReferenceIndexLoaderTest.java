package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;

/**
 * Purpose: property — cold 구간에 한 version 으로 겹쳐 도착한 load 들(요청마다 뜨는 warmup + SQL agent 의
 * lazy load)은 그 version 의 expr 전량 분석을 한 번만 돌리고 결과를 나눠 받는다. 실패한 build 는 다음 load 의
 * 재시도를 막지 않고, build 중 invalidate 된 결과는 cache 에 남지 않는다. 미리 데우기는 진행 중 build 를 기다리지
 * 않는다 — 공용 풀 스레드를 대기로 묶지 않기 위해서다.
 */
@ExtendWith(MockitoExtension.class)
class ExpressionReferenceIndexLoaderTest {

    private static final Long VERSION_ID = 100L;
    private static final String BODY = "SUM(amount)";

    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private ExpressionExprAnalyzer analyzer;

    private final AtomicInteger analyzeCalls = new AtomicInteger();
    private final CountDownLatch analyzeEntered = new CountDownLatch(1);
    private final CountDownLatch analyzeRelease = new CountDownLatch(1);

    private ExpressionReferenceIndexLoader loader;

    @BeforeEach
    void setUp() {
        loader = new ExpressionReferenceIndexLoader(expressionRepository, layerVersionRepository, analyzer);
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(SemanticExpression.builder().versionId(VERSION_ID).name("e1").expr(BODY).build()));
    }

    @Test
    @DisplayName("진행 중 build 에 겹친 load 는 새로 분석하지 않고 그 build 결과를 받는다")
    void concurrentColdLoadsShareOneBuild() throws Exception {
        blockingAnalyze();

        AtomicReference<Map<String, ExprReferences>> first = new AtomicReference<>();
        AtomicReference<Map<String, ExprReferences>> second = new AtomicReference<>();
        Thread warmup = new Thread(() -> first.set(loader.load(VERSION_ID)));
        warmup.start();
        assertThat(analyzeEntered.await(10, TimeUnit.SECONDS)).isTrue();

        Thread lazy = new Thread(() -> second.set(loader.load(VERSION_ID)));
        lazy.start();
        awaitParked(lazy);
        analyzeRelease.countDown();
        warmup.join(10_000);
        lazy.join(10_000);

        assertThat(analyzeCalls).hasValue(1);
        assertThat(first.get()).containsKey(BODY);
        assertThat(second.get()).isSameAs(first.get());
        assertThat(loader.load(VERSION_ID)).isSameAs(first.get());
        assertThat(analyzeCalls).hasValue(1);
    }

    @Test
    @DisplayName("진행 중 build 가 있으면 미리 데우기는 기다리지 않고 곧바로 돌아온다")
    void warmDoesNotWaitForAnInFlightBuild() throws Exception {
        blockingAnalyze();

        Thread first = new Thread(() -> loader.load(VERSION_ID));
        first.start();
        assertThat(analyzeEntered.await(10, TimeUnit.SECONDS)).isTrue();

        Thread warm = new Thread(() -> loader.warm(VERSION_ID, null));
        warm.start();
        warm.join(10_000);
        assertThat(warm.isAlive()).isFalse();
        assertThat(analyzeCalls).hasValue(1);

        analyzeRelease.countDown();
        first.join(10_000);
        loader.warm(VERSION_ID, null);
        assertThat(analyzeCalls).hasValue(1);
    }

    @Test
    @DisplayName("build 가 실패하면 다음 load 가 다시 build 한다")
    void failedBuildDoesNotBlockRetry() {
        when(analyzer.analyzeReferences(eq(VERSION_ID), anyCollection(), any()))
                .thenAnswer(inv -> {
                    if (analyzeCalls.incrementAndGet() == 1) throw new IllegalStateException("analyzer down");
                    return Map.of(BODY, ExprReferences.empty());
                });

        assertThatThrownBy(() -> loader.load(VERSION_ID)).isInstanceOf(IllegalStateException.class);
        assertThat(loader.load(VERSION_ID)).containsKey(BODY);
        assertThat(analyzeCalls).hasValue(2);
    }

    @Test
    @DisplayName("build 중 invalidate 되면 그 결과는 cache 에 남지 않고 다음 load 가 다시 build 한다")
    void invalidateDuringBuildDropsStaleResult() throws Exception {
        blockingAnalyze();

        Thread stale = new Thread(() -> loader.load(VERSION_ID));
        stale.start();
        assertThat(analyzeEntered.await(10, TimeUnit.SECONDS)).isTrue();
        loader.invalidate(VERSION_ID);
        analyzeRelease.countDown();
        stale.join(10_000);

        loader.load(VERSION_ID);
        assertThat(analyzeCalls).hasValue(2);
    }

    // 첫 분석만 analyzeRelease 까지 붙잡는다.
    private void blockingAnalyze() {
        when(analyzer.analyzeReferences(eq(VERSION_ID), anyCollection(), any()))
                .thenAnswer(inv -> {
                    if (analyzeCalls.incrementAndGet() == 1) {
                        analyzeEntered.countDown();
                        assertThat(analyzeRelease.await(10, TimeUnit.SECONDS)).isTrue();
                    }
                    return Map.of(BODY, new ExprReferences(Set.of("sales"), List.of()));
                });
    }

    // 겹친 호출자가 진행 중 build 를 기다리면 park 되고, 잘못해 스스로 분석하면 끝나 버린다 — 어느 쪽이든
    // release 전에 도착이 끝났음을 보장하고, 둘의 차이는 analyzeCalls 가 가른다.
    private static void awaitParked(Thread t) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Set<Thread.State> settled = Set.of(Thread.State.WAITING, Thread.State.TIMED_WAITING, Thread.State.TERMINATED);
        while (!settled.contains(t.getState())) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(5);
        }
    }
}
