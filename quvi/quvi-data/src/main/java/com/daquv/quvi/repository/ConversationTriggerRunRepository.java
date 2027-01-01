package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ConversationTriggerResult;
import com.daquv.quvi.entity.ConversationTriggerRun;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 시각 판정은 모두 DB 의 {@code current_timestamp} 로 한다 — 초 빼기는 HQL 의 duration 산술이라 Hibernate 가 DBMS 마다 맞는 식으로
 * 옮긴다.
 */
public interface ConversationTriggerRunRepository extends Repository<ConversationTriggerRun, String> {

    Optional<ConversationTriggerRun> findByTriggerId(String triggerId);

    List<ConversationTriggerRun> findByUniverseIdIn(Collection<Long> universeIds);

    /**
     * 도는 turn 없이 넣는다. 이미 있으면 기본키 충돌로 실패한다 — 충돌하면 PostgreSQL 은 그 트랜잭션 전체를 무르므로 호출자는 그
     * 트랜잭션을 버린다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO ConversationTriggerRun (triggerId, universeId, revision, lastAttemptAt, lastWorkflowId, lastResult,"
            + " skippedSinceLastRun, lastCalledAt)"
            + " VALUES (:triggerId, :universeId, 0, :lastAttemptAt, :lastWorkflowId, :lastResult, :skipped, :lastCalledAt)")
    int insert(@Param("triggerId") String triggerId, @Param("universeId") Long universeId,
               @Param("lastAttemptAt") LocalDateTime lastAttemptAt, @Param("lastWorkflowId") String lastWorkflowId,
               @Param("lastResult") ConversationTriggerResult lastResult, @Param("skipped") int skipped,
               @Param("lastCalledAt") LocalDateTime lastCalledAt);

    /** 읽은 revision 이 그대로일 때만 고친다 — 1 이면 이겼고, 0 이면 그 사이 다른 쪽이 고쳤다. 도는 turn 의 시작 시각은 받은 그대로다. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ConversationTriggerRun r SET r.revision = r.revision + 1, r.runId = :runId, r.ownerInstanceId = :ownerInstanceId,"
            + " r.ownerBootId = :ownerBootId, r.runStartedAt = :runStartedAt, r.lastAttemptAt = :lastAttemptAt,"
            + " r.lastWorkflowId = :lastWorkflowId, r.lastResult = :lastResult, r.skippedSinceLastRun = :skipped"
            + " WHERE r.triggerId = :triggerId AND r.revision = :revision")
    int advance(@Param("triggerId") String triggerId, @Param("revision") long revision, @Param("runId") String runId,
                @Param("ownerInstanceId") String ownerInstanceId, @Param("ownerBootId") String ownerBootId,
                @Param("runStartedAt") LocalDateTime runStartedAt, @Param("lastAttemptAt") LocalDateTime lastAttemptAt,
                @Param("lastWorkflowId") String lastWorkflowId, @Param("lastResult") ConversationTriggerResult lastResult,
                @Param("skipped") int skipped);

    /** {@link #advance} 와 같되 새 turn 을 세운다 — 시작 시각은 DB 시각이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ConversationTriggerRun r SET r.revision = r.revision + 1, r.runId = :runId, r.ownerInstanceId = :ownerInstanceId,"
            + " r.ownerBootId = :ownerBootId, r.runStartedAt = current_timestamp, r.lastAttemptAt = :lastAttemptAt,"
            + " r.lastWorkflowId = :lastWorkflowId, r.lastResult = :lastResult, r.skippedSinceLastRun = :skipped"
            + " WHERE r.triggerId = :triggerId AND r.revision = :revision")
    int start(@Param("triggerId") String triggerId, @Param("revision") long revision, @Param("runId") String runId,
              @Param("ownerInstanceId") String ownerInstanceId, @Param("ownerBootId") String ownerBootId,
              @Param("lastAttemptAt") LocalDateTime lastAttemptAt, @Param("lastWorkflowId") String lastWorkflowId,
              @Param("lastResult") ConversationTriggerResult lastResult, @Param("skipped") int skipped);

    /**
     * 시작한 지 {@code staleSeconds} 가 지나도록 끝을 받지 못한 turn 을 결과 모름으로 내린다 — 1 이면 내렸다. 시작 시각이 없는 turn 도
     * 내린다. 판정과 쓰기가 한 문장이다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ConversationTriggerRun r SET r.revision = r.revision + 1, r.runId = NULL, r.ownerInstanceId = NULL,"
            + " r.ownerBootId = NULL, r.runStartedAt = NULL, r.lastResult = :unknown"
            + " WHERE r.triggerId = :triggerId AND r.runId IS NOT NULL"
            + " AND (r.runStartedAt IS NULL OR r.runStartedAt <= current_timestamp - (:staleSeconds) second)")
    int expireOverdue(@Param("triggerId") String triggerId, @Param("staleSeconds") long staleSeconds,
                      @Param("unknown") ConversationTriggerResult unknown);

    /** 그 turn 이 시작한 지 {@code staleSeconds} 가 지났으면(시작 시각이 없어도) 1. */
    @Query("SELECT COUNT(r) FROM ConversationTriggerRun r WHERE r.triggerId = :triggerId AND r.runId = :runId"
            + " AND (r.runStartedAt IS NULL OR r.runStartedAt <= current_timestamp - (:staleSeconds) second)")
    long countOverdue(@Param("triggerId") String triggerId, @Param("runId") String runId,
                      @Param("staleSeconds") long staleSeconds);

    /** 행이 있으면 1. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ConversationTriggerRun r SET r.revision = r.revision + 1 WHERE r.triggerId = :triggerId")
    int bump(@Param("triggerId") String triggerId);

    /** 행이 있으면 1. 판정에 쓰지 않는 값이라 revision 을 올리지 않는다 — 불릴 때마다 도는 판정을 다시 하게 만들지 않게. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ConversationTriggerRun r SET r.lastCalledAt = :at WHERE r.triggerId = :triggerId")
    int markCalled(@Param("triggerId") String triggerId, @Param("at") LocalDateTime at);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ConversationTriggerRun r WHERE r.triggerId = :triggerId")
    int deleteByTriggerId(@Param("triggerId") String triggerId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ConversationTriggerRun r WHERE r.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);
}
