package com.daquv.quvi.repository;

import com.daquv.quvi.entity.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

/**
 * quvi_audit_log 접근 — <b>삽입과 읽기뿐이다</b>.
 *
 * <p>함정: {@code JpaRepository} 를 상속하지 말 것. 상속하는 순간 {@code delete}·{@code deleteAll}
 * 이 생기고, 그것을 부르는 정리 코드는 리뷰에서 이상해 보이지 않는다. 연산이 없으면 쓸 방법이 없다 —
 * append-only 를 약속이 아니라 타입으로 만든다.
 */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog auditLog);

    Page<AuditLog> findByActorOrderByLoggedAtDescAuditLogIdDesc(String actor, Pageable pageable);
}
