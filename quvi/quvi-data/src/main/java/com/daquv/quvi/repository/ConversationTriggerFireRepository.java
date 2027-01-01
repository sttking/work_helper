package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ConversationTriggerFire;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시각은 모두 DB 의 {@code current_timestamp} 로 적고 센다 — 어느 instance 로 들어온 호출이든 같은 창을 본다. 초 산술은 HQL 의
 * duration 산술이라 Hibernate 가 DBMS 마다 맞는 식으로 옮긴다.
 */
public interface ConversationTriggerFireRepository extends Repository<ConversationTriggerFire, String> {

    /** 발화 시각은 DB 시각에서 {@code ageSeconds} 앞이다 — 지금 발화는 0. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO ConversationTriggerFire (runId, universeId, triggerId, firedAt)"
            + " VALUES (:runId, :universeId, :triggerId, current_timestamp - (:ageSeconds) second)")
    int insert(@Param("runId") String runId, @Param("universeId") Long universeId, @Param("triggerId") String triggerId,
               @Param("ageSeconds") long ageSeconds);

    /** 그 Trigger 의 마지막 발화로부터 지난 초. 발화가 없으면 null. */
    @Query("SELECT (current_timestamp - MAX(f.firedAt)) by second FROM ConversationTriggerFire f WHERE f.triggerId = :triggerId")
    Long secondsSinceLatestOfTrigger(@Param("triggerId") String triggerId);

    @Query("SELECT COUNT(f) FROM ConversationTriggerFire f WHERE f.universeId = :universeId"
            + " AND f.firedAt > current_timestamp - (:windowSeconds) second")
    long countOfUniverseWithin(@Param("universeId") Long universeId, @Param("windowSeconds") long windowSeconds);

    /** 창 안의 가장 이른 발화로부터 지난 초. 창 안에 발화가 없으면 null. */
    @Query("SELECT (current_timestamp - MIN(f.firedAt)) by second FROM ConversationTriggerFire f WHERE f.universeId = :universeId"
            + " AND f.firedAt > current_timestamp - (:windowSeconds) second")
    Long secondsSinceEarliestOfUniverseWithin(@Param("universeId") Long universeId, @Param("windowSeconds") long windowSeconds);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ConversationTriggerFire f WHERE f.runId = :runId")
    int deleteByRunId(@Param("runId") String runId);

    /** 창 밖으로 나간 기록 — 범위 한 문장으로 지운다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ConversationTriggerFire f WHERE f.universeId = :universeId"
            + " AND f.firedAt <= current_timestamp - (:windowSeconds) second")
    int deleteOfUniverseOutside(@Param("universeId") Long universeId, @Param("windowSeconds") long windowSeconds);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ConversationTriggerFire f WHERE f.triggerId = :triggerId")
    int deleteByTriggerId(@Param("triggerId") String triggerId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ConversationTriggerFire f WHERE f.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);
}
