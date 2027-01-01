package com.daquv.quvi.service.audit;

import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audit Log 한 줄을 <b>자기 트랜잭션</b>에 커밋한다.
 *
 * <p>별도 빈인 이유가 둘이다. 하나는 자기 호출이면 프록시를 안 타 {@code REQUIRES_NEW} 가 안
 * 걸린다는 것이고, 다른 하나는 <b>트랜잭션 시작 자체의 실패</b>까지 {@link AuditLogService} 가
 * 잡을 수 있어야 한다는 것이다 — 같은 빈에 두면 그 실패는 메서드 본문 밖에서 나서 못 잡는다.
 *
 * <p>왜 자기 트랜잭션인가: 본 동작과 같은 트랜잭션에 얹으면 막힌 조작의 롤백이 그 조작을 막았다는
 * 기록까지 걷어간다. 남겨야 하는 쪽이 바로 그 줄이다.
 */
@Component
@RequiredArgsConstructor
class AuditLogWriter {

    private final AuditLogRepository auditLogRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void write(AuditLog row) {
        auditLogRepository.save(row);
    }
}
