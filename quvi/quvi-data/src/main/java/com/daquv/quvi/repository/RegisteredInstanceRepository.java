package com.daquv.quvi.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.RegisteredInstance;
import com.daquv.quvi.entity.RegisteredInstanceId;

/** 생존은 DB 의 {@code current_timestamp} 로 적고 판정한다 — 인스턴스마다 시계가 달라도 서로를 같은 기준으로 본다. */
public interface RegisteredInstanceRepository extends JpaRepository<RegisteredInstance, RegisteredInstanceId> {

    /** 이미 있으면 기본키 충돌로 실패한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO RegisteredInstance (instanceId, bootId, startedAt, seenAt) "
         + "VALUES (:instanceId, :bootId, current_timestamp, current_timestamp)")
    int insert(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 0 이면 행이 없다 — 처음이거나, 다른 인스턴스가 이 process 를 죽었다고 보고 지웠다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RegisteredInstance r SET r.seenAt = current_timestamp "
         + "WHERE r.instanceId = :instanceId AND r.bootId = :bootId")
    int touch(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    @Query("SELECT count(r) FROM RegisteredInstance r WHERE r.seenAt >= current_timestamp - (:staleSeconds) second")
    long countLive(@Param("staleSeconds") long staleSeconds);

    @Query("SELECT count(r) > 0 FROM RegisteredInstance r WHERE r.instanceId = :instanceId AND r.bootId = :bootId "
         + "AND r.seenAt >= current_timestamp - (:staleSeconds) second")
    boolean isLive(@Param("instanceId") String instanceId, @Param("bootId") String bootId,
                   @Param("staleSeconds") long staleSeconds);

    @Query("SELECT r FROM RegisteredInstance r WHERE r.seenAt < current_timestamp - (:staleSeconds) second")
    List<RegisteredInstance> findStale(@Param("staleSeconds") long staleSeconds);

    /** 1 이면 이 호출이 지웠다 — 그 process 의 소유 기록을 거둘 차례도 이 호출의 것이다. 그 사이 되살아났으면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM RegisteredInstance r WHERE r.instanceId = :instanceId AND r.bootId = :bootId "
         + "AND r.seenAt < current_timestamp - (:staleSeconds) second")
    int deleteIfStale(@Param("instanceId") String instanceId, @Param("bootId") String bootId,
                      @Param("staleSeconds") long staleSeconds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM RegisteredInstance r WHERE r.instanceId = :instanceId AND r.bootId = :bootId")
    int deleteOne(@Param("instanceId") String instanceId, @Param("bootId") String bootId);
}
