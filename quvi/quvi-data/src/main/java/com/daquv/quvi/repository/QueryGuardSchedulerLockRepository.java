package com.daquv.quvi.repository;

import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.QueryGuardSchedulerLock;

import jakarta.persistence.LockModeType;

@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardSchedulerLockRepository extends JpaRepository<QueryGuardSchedulerLock, Long> {

    /**
     * sentinel 행(lock_id=1)을 비관적 쓰기 락으로 획득한다. 호출 트랜잭션이 끝날 때까지 다른
     * 인스턴스의 동일 호출을 블록해 스케줄러 결정 구간을 직렬화한다. 벤더중립 — JPA 비관락은
     * Oracle/PostgreSQL/MySQL/H2 모두 {@code SELECT ... FOR UPDATE} 로 매핑된다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM QueryGuardSchedulerLock l WHERE l.lockId = 1")
    Optional<QueryGuardSchedulerLock> acquire();

    /** sentinel 행을 INSERT 로만 넣는다 — 이미 있으면 {@code DataIntegrityViolationException} 이고 그 행은 그대로다. */
    @Transactional
    @Modifying
    @Query(value = "INSERT INTO quvi_yaja_scheduler_lock (lock_id) VALUES (:lockId)", nativeQuery = true)
    int insertSentinel(@Param("lockId") long lockId);
}
