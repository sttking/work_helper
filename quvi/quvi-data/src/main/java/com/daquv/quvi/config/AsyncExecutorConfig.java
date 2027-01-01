package com.daquv.quvi.config;

import com.daquv.quvi.util.Async;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * 전용 비동기 executor — {@link ThreadContextTaskDecorator} 로 제출한 스레드의 신원·Masking 관리 화면 묶음·요청 문맥·MDC 를
 * 작업에 싣는다. 함정: 풀을 더하거나 고칠 때 decorator 를 log 용으로 보고 빼면, 사람이 시킨 일이 그 사람의 신원과 Masking
 * 범위 없이 돈다. {@code ForkJoinPool.commonPool()} 로 가는 작업은 이 문맥을 받지 못한다.
 */
@Slf4j
@Configuration
public class AsyncExecutorConfig {

    @Bean(name = "dbExecutor")
    public Executor dbExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(10);
        executor.setMaxPoolSize(50);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("QuviDbExec-");
        executor.setTaskDecorator(new ThreadContextTaskDecorator());
        executor.initialize();
        return executor;
    }

    @EventListener(ContextRefreshedEvent.class)
    public void configureAsyncExecutor() {
        Async.setExecutor(dbExecutor());
        log.debug("Async.setExecutor → dbExecutor — ForkJoinPool.commonPool() 스레드 고갈/데드락 방지");
    }

    // static 은 JVM 에 하나라 이 context 의 executor 를 가리킨 채 닫히면 그 뒤 제출이 모두 거절된다(test JVM 은 context 를 여럿
    // 띄우고 닫는다). 이 event 는 bean 이 내려가기 전에 온다. 다른 context 가 그 사이 넣은 executor 는 건드리지 않는다.
    @EventListener(ContextClosedEvent.class)
    public void releaseAsyncExecutor() {
        Async.clearExecutor(dbExecutor());
    }
}
