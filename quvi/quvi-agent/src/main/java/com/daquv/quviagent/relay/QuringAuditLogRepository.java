package com.daquv.quviagent.relay;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 감사 줄을 <b>나이로만</b> 지우는 유일한 길 — 보관 기간 정리({@link AuditLogRetention})만 쓴다.
 *
 * <p>함정: 지우는 문장에도 {@code logged_at < cutoff} 를 둔다. 아이디 목록만 받는 삭제로 바꾸거나 {@code JpaRepository} 를
 * 상속하면 이 길이 아무 줄이나 지우는 길이 된다.
 */
interface QuringAuditLogRepository extends Repository<QuringAuditLog, String> {

    @Query("SELECT a.auditLogId FROM QuringAuditLog a WHERE a.loggedAt < :cutoff ORDER BY a.loggedAt")
    List<String> findIdsLoggedBefore(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    @Modifying
    @Query("DELETE FROM QuringAuditLog a WHERE a.auditLogId IN :ids AND a.loggedAt < :cutoff")
    int deleteByIdInAndLoggedBefore(@Param("ids") Collection<String> ids, @Param("cutoff") LocalDateTime cutoff);
}
