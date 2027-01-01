package com.daquv.quvi.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 야간 Schedule 전용 executor.
 *
 * <p>corePoolSize=1, maxPoolSize=1, queueCapacity=0 — 동시 사이클을 OS 레벨에서 차단.
 * 두 번째 사이클이 들어오면 RejectedExecutionException이 즉시 발생(AbortPolicy)하여
 * 호출자가 거부 응답을 명확히 받을 수 있다. quvi_query_guard_run.status=RUNNING 검사는
 * 그 위의 추가 안전망.</p>
 */
@Slf4j
@Configuration
public class QueryGuardScheduleConfig {

    @Bean(name = "queryGuardScheduleExecutor")
    public Executor queryGuardScheduleExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("QueryGuardSchedule-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }
}
