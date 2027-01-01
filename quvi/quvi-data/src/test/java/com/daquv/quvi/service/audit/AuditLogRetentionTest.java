package com.daquv.quvi.service.audit;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.AuditLogRetentionRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보관 기간 정리는 기간이 켜졌을 때만, 자른 시각보다 앞선 줄만 지운다.
 *
 * <p>잠그는 주장: 기본(0)은 아무것도 지우지 않고, 켜면 자른 시각 앞의 줄만 가고 뒤의 줄은 남으며, 지운 일은 그 자체로
 * Audit Log 에 한 줄 남고(중간 조각이 실패해도 이미 지운 만큼은 남고), 다른 instance 가 lease 를 쥔 동안은 지우지 않는다.
 *
 * Rule: AU-C10, AU-I1
 */
class AuditLogRetentionTest extends BaseIntegrationTest {

    private static final String ACTOR = "retention-test-actor";

    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AuditLogRetentionRepository retentionRepository;
    @Autowired private AuditLogService auditLogService;
    @Autowired private SchedulerLockService lockService;
    @Autowired private InstanceIdProvider instanceIdProvider;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    // lease 는 자기 트랜잭션에서 커밋되므로 테스트 롤백이 거두지 않는다.
    @AfterEach
    void releaseTheOtherInstancesLease() {
        lockService.release(SchedulerLock.LOCK_AUDIT_LOG_RETENTION, "instance-other");
    }

    @Test
    void 기간이_꺼져_있으면_오래된_줄도_지우지_않는다() {
        long old = lineAged(ACTOR, 4000);

        scheduler(0).purgeExpired();

        assertThat(exists(old)).isTrue();
    }

    @Test
    void 켜면_자른_시각_앞의_줄만_지우고_뒤의_줄은_남긴다() {
        long old = lineAged(ACTOR, 40);
        long recent = lineAged(ACTOR, 10);

        scheduler(30).purgeExpired();

        assertThat(exists(old)).as("기간이 지난 줄").isFalse();
        assertThat(exists(recent)).as("기간 안의 줄").isTrue();
    }

    @Test
    void 한_조각보다_많아도_다_지우고_지운_일을_한_줄_남긴다() {
        long first = lineAged(ACTOR, 400);
        for (int i = 0; i < 1100; i++) {
            lineAged(ACTOR, 400);
        }
        long recent = lineAged(ACTOR, 1);

        int deleted = scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(deleted).isGreaterThanOrEqualTo(1101);
        assertThat(exists(first)).isFalse();
        assertThat(exists(recent)).isTrue();
        AuditLog line = auditLogRepository.findByActorOrderByLoggedAtDescAuditLogIdDesc(
                AuditLogService.ACTOR_AUDIT_LOG_RETENTION, PageRequest.of(0, 1)).getContent().get(0);
        assertThat(line.getAction()).isEqualTo(AuditLogService.ACTION_AUDIT_LOG_PURGE);
        assertThat(line.isAllowed()).isTrue();
        assertThat(line.getRequestSummary()).isEqualTo("deleted=" + deleted + " retentionDays=30");
    }

    @Test
    void 지울_것이_없으면_줄을_남기지_않는다() {
        long before = count(AuditLogService.ACTOR_AUDIT_LOG_RETENTION);

        int deleted = scheduler(30).purgeBefore(LocalDateTime.now().minusYears(50));

        assertThat(deleted).isZero();
        assertThat(count(AuditLogService.ACTOR_AUDIT_LOG_RETENTION)).isEqualTo(before);
    }

    @Test
    void 뒤_조각이_실패해도_앞_조각이_지운_줄은_한_줄_남긴다() {
        AuditLogRetentionRepository failingSecondSlice = mock(AuditLogRetentionRepository.class);
        when(failingSecondSlice.findIdsLoggedBefore(any(), any()))
                .thenReturn(List.of(1L, 2L, 3L))
                .thenThrow(new IllegalStateException("db down"));
        when(failingSecondSlice.deleteByIdInAndLoggedBefore(any(), any())).thenReturn(3);
        AuditLogRetentionScheduler scheduler = new AuditLogRetentionScheduler(failingSecondSlice, auditLogService,
                lockService, instanceIdProvider, transactionManager);
        ReflectionTestUtils.setField(scheduler, "retentionDays", 30);
        long before = count(AuditLogService.ACTOR_AUDIT_LOG_RETENTION);

        assertThatThrownBy(() -> scheduler.purgeBefore(LocalDateTime.now().minusDays(30)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(count(AuditLogService.ACTOR_AUDIT_LOG_RETENTION)).isEqualTo(before + 1);
        AuditLog line = auditLogRepository.findByActorOrderByLoggedAtDescAuditLogIdDesc(
                AuditLogService.ACTOR_AUDIT_LOG_RETENTION, PageRequest.of(0, 1)).getContent().get(0);
        assertThat(line.getRequestSummary()).isEqualTo("deleted=3 retentionDays=30");
    }

    @Test
    void 다른_instance_가_lease_를_쥐고_있으면_지우지_않는다() {
        long old = lineAged(ACTOR, 40);
        assertThat(lockService.tryAcquire(SchedulerLock.LOCK_AUDIT_LOG_RETENTION, "instance-other", 600)).isTrue();

        scheduler(30).purgeExpired();

        assertThat(exists(old)).isTrue();
    }

    @Test
    void 지우는_문장은_자른_시각_앞이_아니면_줄을_건드리지_않는다() {
        long recent = lineAged(ACTOR, 1);

        int deleted = retentionRepository.deleteByIdInAndLoggedBefore(List.of(recent),
                LocalDateTime.now().minusDays(30));

        assertThat(deleted).isZero();
        assertThat(exists(recent)).isTrue();
    }

    private AuditLogRetentionScheduler scheduler(int retentionDays) {
        AuditLogRetentionScheduler scheduler = new AuditLogRetentionScheduler(retentionRepository, auditLogService,
                lockService, instanceIdProvider, transactionManager);
        ReflectionTestUtils.setField(scheduler, "retentionDays", retentionDays);
        return scheduler;
    }

    // 줄의 시각은 기록하는 쪽이 now() 로 찍는다 — 나이 든 줄은 저장한 뒤 시각만 옮겨 만든다(테스트만 하는 일).
    private long lineAged(String actor, int days) {
        AuditLog saved = auditLogRepository.save(AuditLog.builder().actor(actor).action("test.retention")
                .target("t").allowed(true).build());
        entityManager.flush();
        jdbc.update("UPDATE quvi_audit_log SET logged_at = ? WHERE audit_log_id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(days)), saved.getAuditLogId());
        return saved.getAuditLogId();
    }

    private boolean exists(long id) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM quvi_audit_log WHERE audit_log_id = ?",
                Integer.class, id);
        return n != null && n > 0;
    }

    private long count(String actor) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM quvi_audit_log WHERE actor = ?", Long.class, actor);
        return n == null ? 0 : n;
    }
}
