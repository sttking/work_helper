package com.daquv.quviagent.relay;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * 보관 기간이 지난 감사 줄을 지운다. 기간이 0 이하이면 아무것도 하지 않는다 — 기본이 영구 보관이다.
 *
 * <p>invariant: 지우는 것은 {@code logged_at} 이 자른 시각보다 앞선 줄뿐이다. 줄을 고치거나 나이 말고 다른 조건으로 고르는 길은
 * 없다. 지운 것이 있으면 그 일을 감사에 한 줄 남긴다.
 *
 * <p>why: 한 주기에 한 인스턴스만 돌게 하는 lease 는 아직 이 체인에 없다(후속 이슈). 지우는 문장이 나이 조건 하나라 동시에 돌려도
 * 결과가 같고, 교착으로 한 조각이 실패하면 다음 주기가 잇는다.
 */
@Slf4j
final class AuditLogRetention {

    static final String ACTOR = "audit-log-retention";

    // quvi-data 의 보관 기간 정리와 같은 값 — 한 문장이 건드리는 줄 수(IN 목록 상한 1000 아래)와 한 주기의 조각 수.
    private static final int SLICE = 500;
    private static final int MAX_SLICES_PER_CYCLE = 200;

    private final QuringAuditLogRepository repository;
    private final AuditLog audit;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final int retentionDays;

    AuditLogRetention(QuringAuditLogRepository repository, AuditLog audit,
                      PlatformTransactionManager transactionManager, Clock clock, int retentionDays) {
        this.repository = repository;
        this.audit = audit;
        this.transactionManager = transactionManager;
        this.clock = clock;
        this.retentionDays = retentionDays;
    }

    @Scheduled(fixedRateString = "${quvi.agent.audit-log.retention-interval-ms:3600000}",
            initialDelayString = "${quvi.agent.audit-log.retention-initial-delay-ms:300000}")
    void purgeExpired() {
        if (retentionDays <= 0) {
            return;
        }
        try {
            purgeBefore(clock.instant().minus(Duration.ofDays(retentionDays)));
        } catch (RuntimeException e) {
            log.error("audit_retention_failed cause={}", e.getClass().getSimpleName());
        }
    }

    /** {@code cutoff} 보다 앞선 줄을 지우고 지운 수를 돌려준다. */
    int purgeBefore(Instant cutoff) {
        LocalDateTime before = LocalDateTime.ofInstant(cutoff, ZoneOffset.UTC);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int deleted = 0;
        try {
            for (int slice = 0; slice < MAX_SLICES_PER_CYCLE; slice++) {
                Integer reaped = tx.execute(status -> {
                    List<String> ids = repository.findIdsLoggedBefore(before, PageRequest.of(0, SLICE));
                    return ids.isEmpty() ? 0 : repository.deleteByIdInAndLoggedBefore(ids, before);
                });
                if (reaped == null || reaped == 0) {
                    break;
                }
                deleted += reaped;
            }
        } finally {
            // 조각마다 커밋하므로 뒤 조각이 실패해도 앞 조각이 지운 줄은 이미 사라졌다 — 그만큼은 줄을 남긴다.
            if (deleted > 0) {
                log.info("audit_retention_purged deleted={} before={} retentionDays={}", deleted, cutoff, retentionDays);
                // 항목에는 글칸이 없어 자른 시각을 code 에 둔다(이름꼴이라 그대로 들어간다). 지운 수는 위 로그에 있다.
                audit.record(new AuditEntry(clock.instant(), null, null, ACTOR, AuditEntry.Action.AUDIT_LOG_PURGE,
                        null, null, "before:" + cutoff, null, null));
            }
        }
        return deleted;
    }
}
