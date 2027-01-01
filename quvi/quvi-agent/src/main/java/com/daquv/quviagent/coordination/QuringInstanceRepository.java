package com.daquv.quviagent.coordination;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 생존은 DB 의 {@code current_timestamp} 로 적고 판정한다 — 인스턴스마다 시계가 달라도 서로를 같은 기준으로 본다. */
interface QuringInstanceRepository extends Repository<QuringInstance, QuringInstanceId> {

    /** 이미 있으면 기본키 충돌로 실패한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO QuringInstance (instanceId, bootId, startedAt, seenAt, address) "
            + "VALUES (:instanceId, :bootId, current_timestamp, current_timestamp, :address)")
    int insert(@Param("instanceId") String instanceId, @Param("bootId") String bootId, @Param("address") String address);

    @Query("SELECT r.address FROM QuringInstance r WHERE r.instanceId = :instanceId AND r.bootId = :bootId "
            + "AND r.address IS NOT NULL AND r.seenAt >= current_timestamp - (:staleSeconds) second")
    Optional<String> liveAddress(@Param("instanceId") String instanceId, @Param("bootId") String bootId,
                                 @Param("staleSeconds") long staleSeconds);

    /** 그 이름의 살아 있는 프로세스의 주소, 나중에 뜬 것부터 — 방금 다시 떴으면 이전 boot 의 줄이 한도까지 남아 있다. */
    @Query("SELECT r.address FROM QuringInstance r WHERE r.instanceId = :instanceId AND r.address IS NOT NULL "
            + "AND r.seenAt >= current_timestamp - (:staleSeconds) second ORDER BY r.startedAt DESC")
    List<String> liveAddresses(@Param("instanceId") String instanceId, @Param("staleSeconds") long staleSeconds);

    /** 다른 이름의 살아 있는 프로세스들의 주소, 나중에 뜬 것부터. */
    @Query("SELECT r.address FROM QuringInstance r WHERE r.instanceId <> :instanceId AND r.address IS NOT NULL "
            + "AND r.seenAt >= current_timestamp - (:staleSeconds) second ORDER BY r.startedAt DESC")
    List<String> liveAddressesOfOthers(@Param("instanceId") String instanceId, @Param("staleSeconds") long staleSeconds);

    /** 기동의 첫 걸음이 적어 둔 행에 주소를 채운다. 0 이면 행이 없다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringInstance r SET r.seenAt = current_timestamp, r.address = :address "
            + "WHERE r.instanceId = :instanceId AND r.bootId = :bootId")
    int join(@Param("instanceId") String instanceId, @Param("bootId") String bootId, @Param("address") String address);

    /** 0 이면 행이 없거나 한도를 넘겨 죽은 것으로 세어졌다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringInstance r SET r.seenAt = current_timestamp "
            + "WHERE r.instanceId = :instanceId AND r.bootId = :bootId "
            + "AND r.seenAt >= current_timestamp - (:staleSeconds) second")
    int touch(@Param("instanceId") String instanceId, @Param("bootId") String bootId,
              @Param("staleSeconds") long staleSeconds);

    @Query("SELECT count(r) FROM QuringInstance r WHERE r.seenAt >= current_timestamp - (:staleSeconds) second")
    long countLive(@Param("staleSeconds") long staleSeconds);

    @Query("SELECT count(r) FROM QuringInstance r WHERE r.instanceId = :instanceId AND r.bootId = :bootId "
            + "AND r.seenAt >= current_timestamp - (:staleSeconds) second")
    long countLiveOne(@Param("instanceId") String instanceId, @Param("bootId") String bootId,
                      @Param("staleSeconds") long staleSeconds);

    /** 한도 넘게 늦은 행 전부 — 범위 하나로 지운다. 그 사이 되살아난 행은 조건에 걸리지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringInstance r WHERE r.seenAt < current_timestamp - (:staleSeconds) second")
    int deleteStale(@Param("staleSeconds") long staleSeconds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringInstance r WHERE r.instanceId = :instanceId AND r.bootId = :bootId")
    int deleteOne(@Param("instanceId") String instanceId, @Param("bootId") String bootId);
}
