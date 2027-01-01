package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.AuditLogRetentionRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 보관 기간이 지난 Audit Log 줄을 지운다. 기간이 0 이하이면 아무것도 하지 않는다 — 기본이 영구 보관이다.
 *
 * <p>invariant: 지우는 것은 {@code logged_at} 이 자른 시각보다 앞선 줄뿐이다. 줄을 고치거나 나이 말고 다른 조건으로
 * 고르는 길은 없다.
 *
 * <p>한 주기는 lease 를 잡은 인스턴스 하나만 돌고, 조각마다 자기 트랜잭션으로 커밋한다. 남은 줄은 다음 주기가 잇는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditLogRetentionScheduler {

    // 한 문장이 건드리는 줄 수 — IN 목록의 상한(Oracle 1000)보다 작게, 같은 표의 기록 쓰기를 오래 막지 않을 만큼.
    private static final int SLICE = 500;

    // 한 주기가 지우는 조각 수. 오래 밀린 배포가 첫 주기에 표를 오래 붙들지 않게 하고, 나머지는 다음 주기가 거둔다.
    private static final int MAX_SLICES_PER_CYCLE = 200;

    private static final long LEASE_SECONDS = 600;

    private final AuditLogRetentionRepository retentionRepository;
    private final AuditLogService auditLogService;
    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final PlatformTransactionManager transactionManager;

    @Value("${quvi.audit-log.retention-days:0}")
    private int retentionDays;

    @Scheduled(fixedRateString = "${quvi.audit-log.retention-interval-ms:3600000}",
            initialDelayString = "${quvi.audit-log.retention-initial-delay-ms:300000}")
    public void purgeExpired() {
        if (retentionDays <= 0) {
            return;
        }
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_AUDIT_LOG_RETENTION, instance, LEASE_SECONDS)) {
            return; // 다른 instance 가 이번 주기를 돌고 있다.
        }
        try {
            purgeBefore(LocalDateTime.now().minusDays(retentionDays));
        } catch (Exception e) {
            log.error("Audit Log 보관 기간 정리 중 오류 발생", e);
        } finally {
            lockService.release(SchedulerLock.LOCK_AUDIT_LOG_RETENTION, instance);
        }
    }

    /** {@code cutoff} 보다 앞선 줄을 지우고 지운 수를 돌려준다. 지운 것이 있으면 그 일을 Audit Log 에 한 줄 남긴다. */
    int purgeBefore(LocalDateTime cutoff) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int deleted = 0;
        try {
            for (int slice = 0; slice < MAX_SLICES_PER_CYCLE; slice++) {
                Integer reaped = tx.execute(status -> {
                    List<Long> ids = retentionRepository.findIdsLoggedBefore(cutoff, PageRequest.of(0, SLICE));
                    return ids.isEmpty() ? 0 : retentionRepository.deleteByIdInAndLoggedBefore(ids, cutoff);
                });
                if (reaped == null || reaped == 0) {
                    break;
                }
                deleted += reaped;
            }
        } finally {
            // 조각마다 커밋하므로 뒤 조각이 실패해도 앞 조각이 지운 줄은 이미 사라졌다 — 그만큼은 줄을 남긴다.
            if (deleted > 0) {
                log.info("Audit Log 보관 기간 정리 - {}줄 삭제 (기준: {} 이전, {}일)", deleted, cutoff, retentionDays);
                auditLogService.recordAs(AuditLogService.ACTOR_AUDIT_LOG_RETENTION,
                        AuditLogService.ACTION_AUDIT_LOG_PURGE, "before " + cutoff, true, null,
                        "deleted=" + deleted + " retentionDays=" + retentionDays);
            }
        }
        return deleted;
    }
}
