package com.daquv.quviagent.relay;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.limit.LimitVersions;

import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;

/**
 * 감사를 DB 에 남긴다. 계약대로 던지지 않는다 — 쓰기가 실패하면 {@link LoggingAuditLog} 와 같은 구조화 로그 한 줄로 남기고 삼킨다.
 *
 * <p>why: 감사를 못 쓴다고 도구 호출·쓰기 확인을 막으면 감사 저장소의 고장이 제품 전체의 고장이 된다. 다만 삼킨 줄이 사라지지
 * 않게 같은 칸을 로그로 남긴다(글 값은 원래 없다).
 */
@Slf4j
final class DbAuditLog implements AuditLog {

    private final EntityManager entityManager;
    private final TransactionTemplate tx;
    private final LimitVersions limits;

    DbAuditLog(EntityManager entityManager, PlatformTransactionManager transactionManager, LimitVersions limits) {
        this.entityManager = entityManager;
        this.limits = limits;
        // 호출한 쪽이 트랜잭션 안이어도 감사 쓰기의 실패가 그 트랜잭션을 롤백 전용으로 만들지 못하게 자기 트랜잭션을 쓴다.
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public void record(AuditEntry e) {
        recorded(e);
    }

    @Override
    public boolean recorded(AuditEntry e) {
        try {
            // 근거를 적는 줄은 그 순간의 한도도 가리킨다(BND-I5).
            tx.executeWithoutResult(status -> entityManager.persist(QuringAuditLog.of(e, e.basis() == null ? null : limits.current())));
            return true;
        } catch (RuntimeException failure) {
            log.error("audit_write_failed cause={} action={} session={} workflow={} actor={} tool={} confirmation={} code={} "
                            + "argBytes={} resultBytes={}", failure.getClass().getSimpleName(), e.action(),
                    e.sessionId(), e.workflowId(), e.actor(), e.tool(), e.confirmationId(), e.code(), e.argBytes(),
                    e.resultBytes());
            return false;
        }
    }
}
