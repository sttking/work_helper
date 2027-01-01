package com.daquv.quvi.config.filter;

import java.io.IOException;
import java.util.Map;

import com.daquv.quvi.config.observability.RequestDbStats;
import com.daquv.quvi.config.observability.SlowLogProperties;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 임계를 넘긴 HTTP 요청 한 건을 <b>하위 누적치와 함께</b> 한 줄로 남긴다.
 *
 * <p>원인 후보(앱·DB 부하·DB 서버) 중 어느 구간이 느린지 가르는 상시 신호다. 이 한 줄이 판별표다 —
 * db 가 총 시간의 대부분이면 DB 쪽, 쿼리 수가 수백이면 N+1, 둘 다 아닌데 총 시간이 크면 앱 쪽,
 * acquire 만 크면 풀 고갈이거나 DB 서버가 느린 것이다.
 *
 * <p>MDC 필터 바로 뒤에 놓는다 — MDC 스탬프를 이 라인도 받고, 인증 필터가 하는 DB 조회도 누적에
 * 들어온다.
 *
 * <p>함정: Slow Log 화면이 같은 요청의 개별 slow query 라인과 잇는 키는 <b>스레드 이름 + 시각</b>이다.
 * requestId 는 로그 패턴의 두 번째 괄호로 찍히지만 화면이 읽는 신호 칸에는 없다 — grep 으로 잇는 키다.
 *
 * <p>함정: {@link OncePerRequestFilter} 는 ASYNC 재디스패치에서 돌지 않는다. SSE·긴 async 응답의
 * 총 시간은 {@code chain.doFilter} 반환 시점이 아니라 {@link AsyncListener} 완료 시점에 잰다. 단 SSE(`text/event-stream`)는 재지 않는다 —
 * 오래 열려 있는 것이 그 연결의 일이다.
 */
@Slf4j
@Component
@Order(MdcFilter.SLOW_REQUEST_ORDER)
@RequiredArgsConstructor
public class SlowRequestFilter extends OncePerRequestFilter {

    private final SlowLogProperties properties;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        if (!properties.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        RequestDbStats stats = new RequestDbStats();
        long start = System.nanoTime();
        try (RequestDbStats.Binding binding = RequestDbStats.bind(stats)) {
            filterChain.doFilter(request, response);
        } finally {
            if (request.isAsyncStarted()) {
                // 완료 콜백은 MdcFilter 가 스탬프를 비운 뒤 다른 스레드에서 온다 — 지금 스탬프를 들고 가야 같은 키로 찍힌다.
                request.getAsyncContext().addListener(
                        new CompletionLogger(request, response, stats, start, MDC.getCopyOfContextMap()));
            } else {
                logIfSlow(request, response, stats, System.nanoTime() - start, false);
            }
        }
    }

    private void logIfSlow(HttpServletRequest request, HttpServletResponse response,
                           RequestDbStats stats, long elapsedNanos, boolean async) {
        long elapsedMs = elapsedNanos / 1_000_000L;
        if (elapsedMs < properties.getRequestThresholdMs()) {
            return;
        }
        log.warn("SLOW REQUEST {} {} {}ms status={} (db {}ms/{}q max {}ms, acquire {}ms, async={})",
                request.getMethod(), request.getRequestURI(), elapsedMs, response.getStatus(),
                stats.queryMillis(), stats.queryCount(), stats.maxQueryMillis(), stats.acquireMillis(), async);
    }

    private static boolean isEventStream(HttpServletResponse response) {
        String type = response.getContentType();
        return type != null && type.regionMatches(true, 0, MediaType.TEXT_EVENT_STREAM_VALUE, 0,
                MediaType.TEXT_EVENT_STREAM_VALUE.length());
    }

    /** async 응답의 총 시간 — 컨테이너가 응답을 끝낸 시점까지 포함한다. */
    private final class CompletionLogger implements AsyncListener {

        private final HttpServletRequest request;
        private final HttpServletResponse response;
        private final RequestDbStats stats;
        private final long start;
        private final Map<String, String> logStamp;

        private CompletionLogger(HttpServletRequest request, HttpServletResponse response,
                                 RequestDbStats stats, long start, Map<String, String> logStamp) {
            this.request = request;
            this.response = response;
            this.stats = stats;
            this.start = start;
            this.logStamp = logStamp;
        }

        @Override
        public void onComplete(AsyncEvent event) {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            MDC.setContextMap(logStamp != null ? logStamp : Map.of());
            try {
                // 열어 두는 것이 일인 연결(콘솔·MCP·이벤트 구독의 SSE)은 닫힐 때 수명이 곧 총 시간이다 — 느린 요청으로 남기면 Slow Log 가 연결 수명으로 찬다.
                if (!isEventStream(response)) {
                    logIfSlow(request, response, stats, System.nanoTime() - start, true);
                }
            } finally {
                if (previous == null) MDC.clear(); else MDC.setContextMap(previous);
            }
        }

        @Override
        public void onTimeout(AsyncEvent event) {
            // onComplete 가 뒤따르므로 여기서 또 남기면 같은 요청이 두 줄이 된다.
        }

        @Override
        public void onError(AsyncEvent event) {
            // 위와 같다.
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
            // 재-async 시에도 리스너를 다시 걸어야 onComplete 를 받는다.
            event.getAsyncContext().addListener(this);
        }
    }
}
