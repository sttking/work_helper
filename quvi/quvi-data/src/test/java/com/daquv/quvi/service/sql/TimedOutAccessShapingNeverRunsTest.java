package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.AsyncExecutorSwap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — a bounded access shaping that has not started when its bound passes runs zero times: the
 *          caller has already moved on to the abandoned verdict, so the queued shaping would only hold a thread of
 *          the shared pool that grading batches and SQL analysis also use.
 */
// 공용 executor 를 바꿔 끼운다 — JVM 에 하나뿐인 static 이라 혼자 돈다.
@Isolated
class TimedOutAccessShapingNeverRunsTest {

    private static final String SQL = "SELECT amt FROM sales";

    private ExecutorService pool;
    private CountDownLatch release;
    private AsyncExecutorSwap swap;

    @BeforeEach
    void setUp() {
        // 스레드 하나를 막아 두어, 셰이핑이 큐에서 기다리는 동안 상한이 지나게 한다.
        pool = Executors.newSingleThreadExecutor();
        release = new CountDownLatch(1);
        pool.submit(() -> {
            release.await();
            return null;
        });
        swap = AsyncExecutorSwap.use(pool);
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        pool.shutdownNow();
        swap.close();
    }

    @Test
    void aShapingStillQueuedWhenTheBoundPassesNeverRuns() throws Exception {
        AtomicInteger shapings = new AtomicInteger();
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shape(any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            shapings.incrementAndGet();
            return AccessShaping.notApplied(SQL);
        });
        when(shaping.abandoned(any(), any(), any(), any())).thenReturn(AccessShaping.notApplied(SQL));
        SemanticSqlGateway gateway = new SemanticSqlGateway(mock(SqlServiceFactory.class),
                mock(SlVersionService.class), null, mock(ExecutionUniverseResolver.class),
                mock(SqlSourceRouter.class), new StatementTargetResolver(mock(UniverseService.class), null, null),
                shaping, null);

        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SemanticSqlGateway.Rewritten rewritten = new SemanticSqlGateway.Rewritten(SQL, null, List.of(),
                List.of(), Map.of(), Map.of(), Set.of(), null, null,
                new StatementTargetResolver.Target(null, null, "postgres", analysis));

        gateway.toExecutable(rewritten, SemanticSqlRequest.builder().sql(SQL).userId("u-1").shapeTimeoutMs(50).build());

        release.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        assertThat(shapings).hasValue(0);
    }
}
