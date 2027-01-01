package com.daquv.quviagent.relay;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.limit.LimitVersions;

import jakarta.persistence.EntityManager;

/**
 * 감사 출구는 릴레이를 끈 배포에도 선다 — 로그인·토큰 발급도 여기에 남는다. 저장소는 릴레이와 같은 {@code quvi.agent.relay.store}
 * 로 고른다.
 */
@Configuration
class AuditLogConfig {

    @Bean
    @ConditionalOnProperty(name = "quvi.agent.relay.store", havingValue = "db", matchIfMissing = true)
    AuditLog auditLog(EntityManager entityManager, PlatformTransactionManager transactionManager, LimitVersions limits) {
        return new DbAuditLog(entityManager, transactionManager, limits);
    }

    @Bean
    @ConditionalOnProperty(name = "quvi.agent.relay.store", havingValue = "memory")
    AuditLog loggingAuditLog() {
        return new LoggingAuditLog();
    }
}
