package com.daquv.quvi.repository;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.Lease;

/**
 * 시각은 모두 DB 의 {@code current_timestamp} 로 판정한다 — 쓴 인스턴스와 읽는 인스턴스의 시계가 달라도 답이 같다. 초 더하기는
 * HQL 의 duration 산술이라 Hibernate 가 DBMS 마다 맞는 식으로 옮긴다(native SQL 의 {@code INTERVAL} 은 MSSQL 에 없다).
 */
public interface LeaseRepository extends JpaRepository<Lease, String> {

    /** 만료된(또는 놓인 뒤 남은) lease 를 이 소유자가 가져간다 — 1 이면 가져갔다. 판정과 쓰기가 한 문장이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Lease l SET l.ownerInstanceId = :instanceId, l.ownerBootId = :bootId, "
         + "l.leasedUntil = current_timestamp + (:seconds) second "
         + "WHERE l.leaseKey = :key AND l.leasedUntil IS NOT NULL AND l.leasedUntil <= current_timestamp")
    int takeExpired(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
                    @Param("seconds") long seconds);

    /** 행이 없을 때 처음 잡는다 — 이미 있으면 기본키 충돌로 실패한다(그 행은 그대로다). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO Lease (leaseKey, ownerInstanceId, ownerBootId, leasedUntil) "
         + "VALUES (:key, :instanceId, :bootId, current_timestamp + (:seconds) second)")
    int insertHeld(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
                   @Param("seconds") long seconds);

    /** 이 소유자가 아직 쥐고 있으면 늘린다 — 0 이면 잃었다. 만료됐어도 아무도 가져가지 않았으면 늘린다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Lease l SET l.leasedUntil = current_timestamp + (:seconds) second "
         + "WHERE l.leaseKey = :key AND l.ownerInstanceId = :instanceId AND l.ownerBootId = :bootId")
    int renew(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
              @Param("seconds") long seconds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Lease l WHERE l.leaseKey = :key AND l.ownerInstanceId = :instanceId AND l.ownerBootId = :bootId")
    int release(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 울타리 행 — 소유자·만료 없이 키만. 이미 있으면 기본키 충돌로 실패한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO Lease (leaseKey) VALUES (:key)")
    int insertFence(@Param("key") String key);

    /** 울타리 — 호출 트랜잭션이 끝날 때까지 이 키의 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM Lease l WHERE l.leaseKey = :key")
    Optional<Lease> lockFence(@Param("key") String key);

    /** 만료되지 않은 lease 가 있으면 1. */
    @Query("SELECT COUNT(l) FROM Lease l WHERE l.leaseKey = :key AND l.leasedUntil > current_timestamp")
    long countHeld(@Param("key") String key);

    /** 이 소유자의 만료되지 않은 lease 가 있으면 1. */
    @Query("SELECT COUNT(l) FROM Lease l WHERE l.leaseKey = :key AND l.ownerInstanceId = :instanceId "
         + "AND l.ownerBootId = :bootId AND l.leasedUntil > current_timestamp")
    long countHeldBy(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 이 소유자가 쥔 만료되지 않은 lease 의 수. */
    @Query("SELECT COUNT(l) FROM Lease l WHERE l.ownerInstanceId = :instanceId AND l.ownerBootId = :bootId "
         + "AND l.leasedUntil > current_timestamp")
    long countHeldByOwner(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 소유자가 놓지 못하고 죽은 lease — 만료가 {@code graceSeconds} 넘게 지난 행. 울타리 행(만료 없음)은 건드리지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Lease l WHERE l.leasedUntil < current_timestamp - (:graceSeconds) second")
    int deleteExpiredBefore(@Param("graceSeconds") long graceSeconds);
}
