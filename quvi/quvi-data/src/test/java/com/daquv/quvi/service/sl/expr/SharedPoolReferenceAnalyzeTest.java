package com.daquv.quvi.service.sl.expr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.util.AsyncExecutorSwap;

/**
 * Purpose: incident — 2026-12-02 운영에서 새 버전에 Eval 35건이 동시에 들어오자 공용 풀 스레드가 모두 expression
 * reference 인덱스 build·대기로 묶이고, build 가 같은 풀에 낸 분석이 돌 스레드가 없어 재기동 전까지 멈췄다. 공용 풀
 * 워커에서 부른 분석은 그 풀이 다 찼어도 끝나야 한다.
 */
@Isolated
class SharedPoolReferenceAnalyzeTest {

    @Test
    void analyzingFromAFullSharedPoolWorkerStillCompletes() throws Exception {
        ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
        pool.setCorePoolSize(1);
        pool.setMaxPoolSize(1);
        pool.setQueueCapacity(100);
        pool.setThreadNamePrefix("SharedPoolTest-");
        pool.initialize();
        SqlAnalysisService client = mock(SqlAnalysisService.class);
        when(client.analyze(anyString(), anyBoolean())).thenReturn(null);
        try (AsyncExecutorSwap swap = AsyncExecutorSwap.use(pool)) {
            CompletableFuture<Map<String, ExprReferences>> result = new CompletableFuture<>();
            pool.execute(() -> result.complete(SlExprReferenceBatch.analyze(client,
                    List.of("SUM(a)", "SUM(b)", "SUM(c)"), UnaryOperator.identity(), "test")));

            assertThat(result.get(10, TimeUnit.SECONDS)).containsOnlyKeys("SUM(a)", "SUM(b)", "SUM(c)");
        } finally {
            pool.shutdown();
        }
    }
}
