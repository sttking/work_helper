package com.daquv.quvi.util;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `Async.supplyAsync` 가 caller 의 MDC + SecurityContext 를 child
 *          thread 로 *자동* 전파. 둘 다 ThreadLocal 이라 raw `CompletableFuture.supplyAsync`
 *          쓰면 비어버린다. propagation 깨지면:
 *            - MDC: 모든 async 작업에서 trace log 의 traceId / userId / workflowId 가 NULL →
 *              4계층 trace 가 join 불가
 *            - SecurityContext: async 안에서 `AuthContext.getCurrentUserId()` 가 null →
 *              `QuviApiClientBase.applyAuth()` 가 `X-Quvi-User-Id` 헤더 비워서 시스템간 호출 깨짐
 *              — 병렬화를 검토할 때마다 걸리는 지점이다
 *
 *          Purpose: refactor-safety — `MDC.clear()` 상태에서도 NPE 없이 통과 (caller 가 MDC
 *          세팅 안 했어도 async 자체는 안 깨져야 함).
 *
 *          Purpose: invariant — 일이 제출한 스레드에서 돌았으면 끝난 뒤 그 스레드의 문맥은 그대로다.
 */
// executor 는 JVM 에 하나뿐인 static 이다 — 옆에서 도는 Spring context test 의 Async 작업이 바뀐 executor 로
// 옮겨 가지 않게 혼자 돌고, 끝나면 context 가 넣어 둔 executor 를 되돌린다(null 로 남기면 그 뒤 test 가 commonPool 로 돈다).
@Isolated
public class AsyncTest {

    private Executor previousExecutor;

    @BeforeEach
    public void setUp() {
        previousExecutor = Async.executor();
        Async.setExecutor(null);
        MDC.clear();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    public void tearDown() {
        Async.setExecutor(previousExecutor);
        MDC.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    public void testSupplyAsync_WithMDC_PropagatesContextToChildThread()
            throws ExecutionException, InterruptedException {
        // Given
        Map<String, String> mdcMap = new HashMap<>();
        mdcMap.put("traceId", "test-trace-123");
        mdcMap.put("userId", "user-001");
        MDC.setContextMap(mdcMap);

        // When
        CompletableFuture<Map<String, String>> future = Async.supplyAsync(MDC::getCopyOfContextMap);
        Map<String, String> result = future.get();

        // Then
        assertThat(result).isNotNull();
        assertThat(result).containsEntry("traceId", "test-trace-123");
        assertThat(result).containsEntry("userId", "user-001");
    }

    @Test
    public void testSupplyAsync_WithSecurityContext_PropagatesAuthentication()
            throws ExecutionException, InterruptedException {
        // Given
        SecurityContext ctx = new SecurityContextImpl();
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken("testUser", "password");
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);

        // When
        CompletableFuture<String> future = Async.supplyAsync(() -> {
            SecurityContext childCtx = SecurityContextHolder.getContext();
            if (childCtx.getAuthentication() != null) {
                return childCtx.getAuthentication().getName();
            }
            return null;
        });
        String result = future.get();

        // Then
        assertThat(result).isEqualTo("testUser");
    }

    @Test
    public void testSupplyAsync_WithNullMDC_DoesNotThrow()
            throws ExecutionException, InterruptedException {
        // Given
        MDC.clear();

        // When
        CompletableFuture<String> future = Async.supplyAsync(() -> "ok");
        String result = future.get();

        // Then
        assertThat(result).isEqualTo("ok");
    }

    // 일이 제출한 스레드에서 그대로 도는 경우(이미 끝난 future 에 이어 붙인 일, 호출자 실행) — 끝나고 문맥을 비우면 그 스레드가
    // 제 신원과 log 문맥을 잃는다. 되돌려야 한다.
    @Test
    public void testSupplyAsync_OnSubmittingThread_RestoresItsContext() {
        Async.setExecutor(Runnable::run);
        MDC.put("traceId", "outer");
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken("testUser", "password");
        SecurityContextHolder.getContext().setAuthentication(auth);

        Async.supplyAsync(() -> "ok").join();

        assertThat(MDC.get("traceId")).isEqualTo("outer");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(auth);
    }

}
