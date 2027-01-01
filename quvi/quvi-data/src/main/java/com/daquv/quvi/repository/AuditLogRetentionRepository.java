package com.daquv.quvi.repository;

import com.daquv.quvi.entity.AuditLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * Audit Log 줄을 <b>나이로만</b> 지우는 유일한 길 — 보관 기간 정리({@code AuditLogRetentionScheduler})만 쓴다.
 *
 * <p>함정: 지우는 문장에도 {@code logged_at < cutoff} 를 둔다. 아이디 목록만 받는 삭제로 바꾸면 이 길이 아무 줄이나 지우는
 * 길이 된다. {@code JpaRepository} 를 상속하거나 아이디·조건 없는 삭제를 더하지 말 것 — {@link AuditLogRepository} 가
 * 타입으로 막아 둔 것이 이 길로 되돌아온다.
 */
public interface AuditLogRetentionRepository extends Repository<AuditLog, Long> {

    @Query("SELECT a.auditLogId FROM AuditLog a WHERE a.loggedAt < :cutoff ORDER BY a.auditLogId")
    List<Long> findIdsLoggedBefore(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    @Modifying
    @Query("DELETE FROM AuditLog a WHERE a.auditLogId IN :ids AND a.loggedAt < :cutoff")
    int deleteByIdInAndLoggedBefore(@Param("ids") Collection<Long> ids, @Param("cutoff") LocalDateTime cutoff);
}
