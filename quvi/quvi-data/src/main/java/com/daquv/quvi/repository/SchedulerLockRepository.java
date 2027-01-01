package com.daquv.quvi.repository;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.SchedulerLock;

public interface SchedulerLockRepository extends JpaRepository<SchedulerLock, Long> {

    /**
     * 배타 domain 하나의 sentinel 행을 비관적 쓰기 락으로 획득한다. 호출 트랜잭션이 끝날 때까지 <b>같은
     * 이름에 대한</b> 다른 인스턴스의 호출을 블록해 실행 결정 구간을 직렬화한다 — 다른 이름의 행은 막지
     * 않는다(작업끼리 서로 굶기지 않게). 벤더중립 — JPA 비관락은 Oracle/PostgreSQL/MySQL/H2 모두
     * {@code SELECT ... FOR UPDATE} 로 매핑된다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM SchedulerLock l WHERE l.lockName = :lockName")
    Optional<SchedulerLock> acquire(@Param("lockName") String lockName);

    /** sentinel 행을 INSERT 로만 넣는다 — 이미 있으면 {@code DataIntegrityViolationException} 이고 그 행은 그대로다. */
    @Transactional
    @Modifying
    @Query(value = "INSERT INTO quvi_note_scheduler_lock (lock_id, lock_name) VALUES (:lockId, :lockName)",
           nativeQuery = true)
    int insertSentinel(@Param("lockId") long lockId, @Param("lockName") String lockName);
}
