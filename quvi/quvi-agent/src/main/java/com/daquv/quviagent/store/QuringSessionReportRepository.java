package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringSessionReportRepository extends Repository<QuringSessionReport, String> {

    QuringSessionReport save(QuringSessionReport report);

    Optional<QuringSessionReport> findById(String reportId);

    // 턴이 끝났는데 아직 도는 것으로 적힌 결과 — 끝을 알린 인스턴스가 죽었어도 이 질의가 거둔다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionReport r SET r.reportStatus = 'ready', r.readyAt = :now WHERE r.reportStatus = 'running'"
            + " AND NOT EXISTS (SELECT 1 FROM QuringWorkflow w WHERE w.workflowId = r.workflowId"
            + " AND w.workflowStatus = 'running')")
    int readyEnded(@Param("now") LocalDateTime now);

    @Query("SELECT DISTINCT r.parentSessionId FROM QuringSessionReport r WHERE r.reportStatus = 'ready'")
    List<String> parentsWaiting();

    @Query("SELECT r FROM QuringSessionReport r WHERE r.parentSessionId = :parent AND r.reportStatus = 'ready'"
            + " ORDER BY r.readyAt, r.reportId")
    List<QuringSessionReport> waitingFor(@Param("parent") String parentSessionId);

    @Query("SELECT COUNT(r) FROM QuringSessionReport r WHERE r.sessionId = :id AND r.parentSessionId = :parent"
            + " AND r.reportStatus IN ('running', 'ready')"
            + " AND (r.questionId IS NULL OR r.questionId NOT IN ('$idle', '$held', '$answer'))")
    long countUntold(@Param("id") String sessionId, @Param("parent") String parentSessionId);

    @Query("SELECT COUNT(r) FROM QuringSessionReport r, QuringWorkflow w WHERE r.sessionId = :id"
            + " AND r.parentSessionId = :parent AND r.questionId IS NULL AND r.reportStatus = 'delivered'"
            + " AND w.workflowId = r.workflowId AND w.workflowEnd >= :at")
    long countToldAfter(@Param("id") String sessionId, @Param("parent") String parentSessionId,
                        @Param("at") LocalDateTime at);

    /** 그 대화의 턴 가운데 결과나 답을 그 기본 채팅에 전한 것 — 질문만 전한 턴과, 전한 턴이 말없이 끝나 사람이 듣지 못한 것은 아니다. */
    @Query("SELECT r.workflowId FROM QuringSessionReport r WHERE r.sessionId = :id AND r.parentSessionId = :parent"
            + " AND r.reportStatus = 'delivered' AND (r.questionId IS NULL OR r.questionId = '$answer')"
            + " AND NOT EXISTS (SELECT 1 FROM QuringNode n WHERE n.workflowId = r.deliveredWorkflowId"
            + " AND n.nodeName = '" + DbWorkflowLog.QUIET_NODE + "')")
    List<String> toldTurns(@Param("id") String sessionId, @Param("parent") String parentSessionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionReport r SET r.reportStatus = 'delivered', r.deliveredAt = :now,"
            + " r.deliveredWorkflowId = :workflowId WHERE r.reportId IN :ids AND r.reportStatus = 'ready'")
    int delivered(@Param("ids") Collection<String> reportIds, @Param("workflowId") String workflowId,
                  @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionReport r SET r.reportStatus = 'dropped' WHERE r.reportId IN :ids"
            + " AND r.reportStatus = 'ready'")
    int dropped(@Param("ids") Collection<String> reportIds);

    /** 그 대화의 끊긴 턴의 결과 가운데 아직 전하지 않은 것 — 이어 선 턴의 결과가 대신 간다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionReport r SET r.reportStatus = 'dropped' WHERE r.sessionId = :id"
            + " AND r.parentSessionId = :parent AND r.questionId IS NULL AND r.reportStatus IN ('running', 'ready')"
            + " AND EXISTS (SELECT 1 FROM QuringWorkflow w WHERE w.workflowId = r.workflowId"
            + " AND w.workflowStatus = 'interrupted' AND w.interruptedReason IN ('owner_lost', 'restarted'))")
    int supersedeCutOff(@Param("id") String sessionId, @Param("parent") String parentSessionId);

    /**
     * 전한 결과 가운데 그 뒤로 멈춰 있는 것 — 그 턴이 대화의 마지막 에이전트 턴이고, 대화가 끝난 것으로 적히지 않았고, 아무것도 기다리지
     * 않고, 아직 그렇다고 말한 적이 없다.
     */
    @Query("SELECT r FROM QuringSessionReport r, QuringSession s, QuringWorkflow w WHERE r.questionId IS NULL"
            + " AND r.reportStatus = 'delivered' AND r.deliveredAt < :before AND s.sessionId = r.sessionId"
            + " AND s.parentSessionId = r.parentSessionId AND s.finishedAt IS NULL AND s.deletedAt IS NULL"
            + " AND w.workflowId = r.workflowId"
            + " AND NOT EXISTS (SELECT 1 FROM QuringWorkflow later WHERE later.sessionId = r.sessionId"
            + " AND later.workflowType = 'AGENT' AND later.parentWorkflowId IS NULL AND later.retractedAt IS NULL"
            + " AND later.workflowSeq > w.workflowSeq)"
            + " AND NOT EXISTS (SELECT 1 FROM QuringSessionReport n WHERE n.workflowId = r.workflowId"
            + " AND n.questionId = '$idle')"
            + " AND NOT EXISTS (SELECT 1 FROM QuringSessionWait o WHERE o.sessionId = r.sessionId"
            + " AND o.waitStatus IN ('waiting', 'ready'))"
            + " ORDER BY r.deliveredAt, r.reportId")
    List<QuringSessionReport> idleSince(@Param("before") LocalDateTime before);

    @Query("SELECT r FROM QuringSessionReport r WHERE r.parentSessionId = :parent AND r.reportStatus = 'delivered'"
            + " ORDER BY r.deliveredAt, r.reportId")
    List<QuringSessionReport> deliveredFor(@Param("parent") String parentSessionId);

    /** 그 기본 채팅이 시킨 턴이 지금 도는 대화들. */
    @Query("SELECT DISTINCT r.sessionId FROM QuringSessionReport r, QuringWorkflow w WHERE r.parentSessionId = :parent"
            + " AND r.questionId IS NULL AND r.reportStatus = 'running' AND w.workflowId = r.workflowId"
            + " AND w.workflowStatus = 'running'")
    List<String> runningFor(@Param("parent") String parentSessionId);

    /** 기본 채팅의 한 턴이 소식을 전한 작업창 sessionId 목록. */
    @Query("SELECT DISTINCT r.sessionId FROM QuringSessionReport r WHERE r.parentSessionId = :parent"
            + " AND r.deliveredWorkflowId = :workflowId AND r.reportStatus = 'delivered'")
    List<String> deliveredSessions(@Param("parent") String parentSessionId, @Param("workflowId") String workflowId);
}
