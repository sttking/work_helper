package com.daquv.quviagent.usage;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.coordination.Sweeper;

@Configuration
class UsageConfig {

    @Bean
    Sweeper usageRetention(QuringAccountUsageRepository accounts, QuringModelUsageRepository models, UsageRetention.Days days,
                           PlatformTransactionManager transactionManager,
                           @Value("${quvi.agent.usage-retention.interval-ms:3600000}") long intervalMs,
                           @Value("${quvi.agent.usage-retention.initial-delay-ms:600000}") long delayMs) {
        return new UsageRetention(List.of(
                new UsageRetention.Rows(accounts::firstBucket, accounts::deleteBefore),
                new UsageRetention.Rows(models::firstBucket, models::deleteBefore)), days, transactionManager, Clock.systemUTC(), Duration.ofMillis(intervalMs),
                Duration.ofMillis(delayMs));
    }
}
