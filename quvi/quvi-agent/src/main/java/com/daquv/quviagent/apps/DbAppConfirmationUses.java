package com.daquv.quviagent.apps;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 인스턴스들이 한 DB 로 나누는 확인 표 쓰기 — 기본 키가 "한 번만" 을 가른다: 같은 표를 두 인스턴스가 동시에 받아도 INSERT 하나만 이긴다. */
final class DbAppConfirmationUses implements AppConfirmationUses {

    // 지운 표를 너무 일찍 잊으면 수명 안의 표가 다시 쓰인다 — 인스턴스 사이 시계 차이까지 넉넉히 둔다.
    private static final long GRACE_SECONDS = 600;

    private final QuringAppConfirmationUseRepository repository;
    private final TransactionTemplate tx;
    private final Clock clock;

    DbAppConfirmationUses(QuringAppConfirmationUseRepository repository, PlatformTransactionManager txm, Clock clock) {
        this.repository = repository;
        this.tx = new TransactionTemplate(txm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    @Override
    public boolean claim(String confirmationId, Instant expiresAt) {
        try {
            tx.executeWithoutResult(s -> {
                repository.deleteExpiredBefore(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
                        .minusSeconds(GRACE_SECONDS));
                repository.saveAndFlush(new QuringAppConfirmationUse(confirmationId,
                        LocalDateTime.ofInstant(expiresAt, ZoneOffset.UTC)));
            });
            return true;
        } catch (DataIntegrityViolationException e) {
            return false;
        }
    }
}
