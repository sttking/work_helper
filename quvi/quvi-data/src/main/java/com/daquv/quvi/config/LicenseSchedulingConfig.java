package com.daquv.quvi.config;

import com.daquv.quvi.service.auth.DeploymentLicense;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;

/**
 * 모든 {@code @Scheduled} 가 도는 풀 — License 가 서비스를 거절하는 동안은 실행마다 건너뛴다. 요청 없이 도는 일(Conversation
 * Trigger·Pipeline 일정·수집·알림 발송·보존 정리)은 입구의 관문을 지나지 않으므로 여기서 멈춘다. 멈춘 동안 DB 를 고치는 일이
 * 없도록 보존 정리도 함께 멈춘다.
 *
 * <p>함정: 이 풀 밖에서 일을 여는 스케줄러를 새로 두면 그 일은 License 와 무관하게 돈다 — {@code LicenseStopsEveryScheduleTest}
 * 가 그런 자리의 목록을 잠근다.
 */
@Configuration
public class LicenseSchedulingConfig {

    // 시험의 공유 context 만 끈다(application-test.yml) — 일정의 tick 이 시험이 잡은 락·공유 표와 부딪쳐 경쟁을 보는 시험이 가끔 깨졌다.
    // new 로 만든 config(License 시험)는 켜진 채다.
    @Value("${quvi.scheduling.enabled:true}")
    private boolean enabled = true;

    // 이름이 taskScheduler 여야 @Scheduled 가 이 풀을 고른다(WebSocket 의 SockJS 스케줄러가 함께 있어도). pool-size 등
    // spring.task.scheduling.* 는 builder 가 그대로 싣는다.
    @Bean(name = "taskScheduler")
    public ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder, DeploymentLicense license) {
        return builder.configure(new Licensed(license, enabled));
    }

    // trap: setTaskDecorator 로 감싸면 안 된다 — decorator 는 주기 작업의 실행 callback 을 감싸서, 한 번 건너뛰면 다음 실행이
    // 다시 잡히지 않아 그 작업이 영영 멈춘다. 그래서 넘겨받은 작업 자체를 감싼다.
    static final class Licensed extends ThreadPoolTaskScheduler {

        private final DeploymentLicense license;
        private final boolean enabled;

        Licensed(DeploymentLicense license, boolean enabled) {
            this.license = license;
            this.enabled = enabled;
        }

        private Runnable licensed(Runnable task) {
            return () -> {
                if (enabled && license.serving()) {
                    task.run();
                }
            };
        }

        @Override
        public void execute(Runnable task) {
            super.execute(licensed(task));
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable task, Trigger trigger) {
            return super.schedule(licensed(task), trigger);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable task, Instant startTime) {
            return super.schedule(licensed(task), startTime);
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Instant startTime, Duration period) {
            return super.scheduleAtFixedRate(licensed(task), startTime, period);
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Duration period) {
            return super.scheduleAtFixedRate(licensed(task), period);
        }

        @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Instant startTime, Duration delay) {
            return super.scheduleWithFixedDelay(licensed(task), startTime, delay);
        }

        @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Duration delay) {
            return super.scheduleWithFixedDelay(licensed(task), delay);
        }
    }
}
