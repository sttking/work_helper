package com.daquv.quvi.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.daquv.quvi.config.observability.RequestDbStats;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingViewer;

/**
 * Purpose: invariant — 데코레이트된 풀에서 도는 일은 제출한 스레드와 같은 문맥(신원·log 문맥·요청 속성·요청 DB 누적·Masking 관리
 * 화면 묶음)으로 돌고, 일이 끝난 worker 에는 아무것도 남지 않는다. 하나라도 빠지면 풀 위의 일만 다른
 * 사람의 일이 된다.
 */
class TaskDecoratorCarriesSubmitterContextTest {

    private record Seen(Map<String, String> mdc, Authentication actor, RequestAttributes request,
                        RequestDbStats dbStats, MaskingViewer.Scope maskingScope) {
        static Seen now() {
            Map<String, String> mdc = MDC.getCopyOfContextMap();
            return new Seen(mdc == null || mdc.isEmpty() ? null : mdc,
                    SecurityContextHolder.getContext().getAuthentication(), RequestContextHolder.getRequestAttributes(),
                    RequestDbStats.current(), MaskingViewer.currentScope());
        }
    }

    @AfterEach
    void clearSubmitterThread() {
        MDC.clear();
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        MaskingViewer.set(null);
    }

    @Test
    void taskRunsWithTheSubmittersContextAndLeavesTheWorkerClean() throws Exception {
        Authentication actor = new UsernamePasswordAuthenticationToken("user1", null, List.of());
        RequestAttributes request = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestDbStats dbStats = new RequestDbStats();
        MaskingViewer.Scope maskingScope = new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, false);
        MDC.put("traceId", "t-1");
        SecurityContextHolder.getContext().setAuthentication(actor);
        RequestContextHolder.setRequestAttributes(request);
        MaskingViewer.set(maskingScope);

        AtomicReference<Seen> seenInTask = new AtomicReference<>();
        AtomicReference<Seen> seenAfterTask = new AtomicReference<>();
        Runnable decorated;
        try (RequestDbStats.Binding s = RequestDbStats.bind(dbStats)) {
            decorated = new ThreadContextTaskDecorator().decorate(() -> seenInTask.set(Seen.now()));
        }
        Thread worker = new Thread(() -> {
            decorated.run();
            seenAfterTask.set(Seen.now());
        });
        worker.start();
        worker.join(10_000);

        assertThat(seenInTask.get())
                .isEqualTo(new Seen(Map.of("traceId", "t-1"), actor, request, dbStats, maskingScope));
        assertThat(seenAfterTask.get()).isEqualTo(new Seen(null, null, null, null, null));
    }
}
