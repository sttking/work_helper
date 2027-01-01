package com.daquv.quvi.config;

import com.daquv.quvi.config.observability.RequestDbStats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 요청 thread 가 Spring MVC async 로 넘긴 일(내려받기의 StreamingResponseBody)이 쓴 DB 는 그 요청의
 * db 합계에 들고, 그 일이 남기는 줄은 요청의 로그 스탬프를 단다.
 *
 * Rule: OBS-A2
 */
class AsyncRequestExecutorCarriesRequestTest {

    @AfterEach
    void clearStamp() {
        MDC.clear();
    }

    @Test
    void streamedBodyIsSummedIntoTheRequestAndCarriesItsStamp() throws Exception {
        AsyncTaskExecutor executor = configuredExecutor();
        RequestDbStats stats = new RequestDbStats();
        MDC.put("requestId", "req-1");

        String stampOnWorker;
        try (RequestDbStats.Binding binding = RequestDbStats.bind(stats)) {
            stampOnWorker = executor.submit(() -> {
                RequestDbStats.current().addQuery(40_000_000L);
                return MDC.get("requestId");
            }).get(10, TimeUnit.SECONDS);
        }

        assertThat(stats.queryCount()).isEqualTo(1);
        assertThat(stats.queryMillis()).isEqualTo(40);
        assertThat(stampOnWorker).isEqualTo("req-1");
    }

    private static AsyncTaskExecutor configuredExecutor() {
        Exposed configurer = new Exposed();
        new WebMvcConfig().configureAsyncSupport(configurer);
        AsyncTaskExecutor executor = configurer.executor();
        assertThat(executor).as("async 요청 executor 를 앱이 세워야 한다 — 기본값은 요청의 바인딩을 옮기지 않는다").isNotNull();
        return executor;
    }

    private static final class Exposed extends AsyncSupportConfigurer {
        AsyncTaskExecutor executor() {
            return getTaskExecutor();
        }
    }
}
