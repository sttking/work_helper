package com.daquv.quviagent.relay;

import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 상태를 옮기는 문장은 모두 {@code status = 'waiting'} 조건부 갱신이다 — 몇 줄이 바뀌었는지가 승자를 정한다. 만료는 DB 의
 * {@code current_timestamp} 로 판정한다.
 */
interface QuringConfirmationRepository extends Repository<QuringConfirmation, String> {

    Optional<QuringConfirmation> findById(String confirmationId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO QuringConfirmation (confirmationId, sessionId, workflowId, ownerId, tool, summaryBytes, "
            + "status, createdAt, expiresAt) VALUES (:id, :sessionId, :workflowId, :ownerId, :tool, :summaryBytes, "
            + "'waiting', current_timestamp, current_timestamp + (:ttlSeconds) second)")
    int insert(@Param("id") String id, @Param("sessionId") String sessionId,
               @Param("workflowId") String workflowId, @Param("ownerId") String ownerId, @Param("tool") String tool,
               @Param("summaryBytes") int summaryBytes, @Param("ttlSeconds") long ttlSeconds);

    @Query("SELECT c.status FROM QuringConfirmation c WHERE c.confirmationId = :id")
    Optional<String> statusOf(@Param("id") String id);

    /**
     * 결정 — 만료 전이고 그 턴이 아직 도는 중인 대기 한 줄을 승인·거절로 옮긴다. 1 이면 이 호출이 결정했다. 두 인스턴스가 같은
     * 확인을 동시에 눌러도 1 을 받는 것은 하나뿐이다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringConfirmation c SET c.status = :target, c.decidedBy = :by, c.decidedAt = current_timestamp "
            + "WHERE c.confirmationId = :id AND c.status = 'waiting' AND c.expiresAt > current_timestamp "
            + "AND EXISTS (SELECT 1 FROM QuringWorkflow t WHERE t.workflowId = c.workflowId AND t.workflowStatus = 'running')")
    int decide(@Param("id") String id, @Param("target") String target, @Param("by") String by);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringConfirmation c SET c.status = 'expired' "
            + "WHERE c.confirmationId = :id AND c.status = 'waiting' AND c.expiresAt <= current_timestamp")
    int expire(@Param("id") String id);

    /** 기다리던 쪽이 멈췄다(턴 중지). 1 이면 이 호출이 옮겼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringConfirmation c SET c.status = 'cancelled' "
            + "WHERE c.confirmationId = :id AND c.status = 'waiting'")
    int cancel(@Param("id") String id);

    /** 이 확인이 도구 호출을 풀어 준 승인이었고 그 호출이 끝났다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringConfirmation c SET c.status = 'done' WHERE c.confirmationId = :id AND c.status = 'approved'")
    int done(@Param("id") String id);

    /** 턴이 더는 돌지 않는데 아직 대기인 확인 — 기다리던 프로세스가 사라졌다. 범위 하나로 취소한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringConfirmation c SET c.status = 'cancelled' WHERE c.status = 'waiting' AND NOT EXISTS "
            + "(SELECT 1 FROM QuringWorkflow t WHERE t.workflowId = c.workflowId AND t.workflowStatus = 'running')")
    int cancelOrphaned();

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringConfirmation c SET c.status = 'expired' "
            + "WHERE c.status = 'waiting' AND c.expiresAt <= current_timestamp")
    int expireOverdue();

    /** 끝났고 만료도 {@code graceSeconds} 넘게 지난 확인 — 늦은 결정이 "없다" 가 아니라 "이미 쓰였다·만료했다" 를 듣도록 그때까지 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringConfirmation c WHERE c.status <> 'waiting' "
            + "AND c.expiresAt < current_timestamp - (:graceSeconds) second")
    int deleteEnded(@Param("graceSeconds") long graceSeconds);
}
