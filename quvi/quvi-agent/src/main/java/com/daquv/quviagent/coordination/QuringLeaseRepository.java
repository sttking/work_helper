package com.daquv.quviagent.coordination;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 시각은 모두 DB 의 {@code current_timestamp} 로 판정한다. 초 더하기는 HQL 의 duration 산술이라 Hibernate 가 DBMS 마다 맞는
 * 식으로 옮긴다(native SQL 의 {@code INTERVAL} 은 MSSQL 에 없다).
 */
interface QuringLeaseRepository extends Repository<QuringLease, String> {

    /** 만료된 lease 를 이 소유자가 가져간다 — 1 이면 가져갔다. 판정과 쓰기가 한 문장이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringLease l SET l.ownerInstanceId = :instanceId, l.ownerBootId = :bootId, "
            + "l.leasedUntil = current_timestamp + (:seconds) second "
            + "WHERE l.leaseKey = :key AND l.leasedUntil <= current_timestamp")
    int takeExpired(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
                    @Param("seconds") long seconds);

    /** 행이 없을 때 처음 잡는다 — 이미 있으면 기본키 충돌로 실패한다(그 행은 그대로다). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO QuringLease (leaseKey, ownerInstanceId, ownerBootId, leasedUntil) "
            + "VALUES (:key, :instanceId, :bootId, current_timestamp + (:seconds) second)")
    int insertHeld(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
                   @Param("seconds") long seconds);

    /** 이 소유자(쌍)가 아직 쥐고 있으면 늘린다 — 0 이면 잃었다. 같은 이름의 다른 boot 는 늘리지 못한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringLease l SET l.leasedUntil = current_timestamp + (:seconds) second "
            + "WHERE l.leaseKey = :key AND l.ownerInstanceId = :instanceId AND l.ownerBootId = :bootId")
    int renew(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId,
              @Param("seconds") long seconds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringLease l WHERE l.leaseKey = :key AND l.ownerInstanceId = :instanceId "
            + "AND l.ownerBootId = :bootId")
    int release(@Param("key") String key, @Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 누가 쥐었든 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringLease l WHERE l.leaseKey = :key")
    int deleteKey(@Param("key") String key);

    @Query("SELECT count(l) FROM QuringLease l WHERE l.leaseKey = :key")
    long countKey(@Param("key") String key);

    /** 이 소유자의 만료되지 않은 lease 가 있으면 1. */
    @Query("SELECT count(l) FROM QuringLease l WHERE l.leaseKey = :key AND l.ownerInstanceId = :instanceId "
            + "AND l.ownerBootId = :bootId AND l.leasedUntil > current_timestamp")
    long countHeldBy(@Param("key") String key, @Param("instanceId") String instanceId,
                     @Param("bootId") String bootId);

    /** 소유자가 놓지 못하고 죽은 lease — 만료가 {@code graceSeconds} 넘게 지난 행. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringLease l WHERE l.leasedUntil < current_timestamp - (:graceSeconds) second")
    int deleteExpiredBefore(@Param("graceSeconds") long graceSeconds);
}
