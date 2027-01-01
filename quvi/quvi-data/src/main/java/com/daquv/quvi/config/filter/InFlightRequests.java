package com.daquv.quvi.config.filter;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 이 instance 가 답하고 있는 요청의 수 — 배포가 멈춰도 되는지 묻는다({@code InstanceController}).
 *
 * <p>열어 둔 알림 스트림({@code text/event-stream})은 세지 않는다: 끝이 없고, 끊기면 client 가 다시 연다. 비동기로 이어지는 다른 응답
 * (파일 내려받기)은 다 나갈 때까지 센다.
 */
@Component
@Order(MdcFilter.IN_FLIGHT_ORDER)
public class InFlightRequests extends OncePerRequestFilter {

    private final AtomicInteger open = new AtomicInteger();

    public int count() {
        return open.get();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return ProbePaths.ALL.contains(path) || ProbePaths.INSTANCE.equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        open.incrementAndGet();
        boolean handedOver = false;
        try {
            chain.doFilter(request, response);
            if (request.isAsyncStarted() && !isEventStream(response)) {
                request.getAsyncContext().addListener(new Closing());
                handedOver = true;
            }
        } finally {
            if (!handedOver) {
                open.decrementAndGet();
            }
        }
    }

    private static boolean isEventStream(HttpServletResponse response) {
        String type = response.getContentType();
        return type != null && type.startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    // 시간 초과·오류 뒤에도 complete 가 온다 — 두 번 빼지 않게 한 번만 센다.
    private final class Closing implements AsyncListener {

        private final AtomicBoolean done = new AtomicBoolean();

        @Override
        public void onComplete(AsyncEvent event) {
            if (done.compareAndSet(false, true)) {
                open.decrementAndGet();
            }
        }

        @Override
        public void onTimeout(AsyncEvent event) {
            // onComplete 가 뒤따른다.
        }

        @Override
        public void onError(AsyncEvent event) {
            // onComplete 가 뒤따른다.
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
            event.getAsyncContext().addListener(this);
        }
    }
}
