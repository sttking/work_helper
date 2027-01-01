package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.daquv.quviagent.adapter.EventPosition;

interface QuringWorkflowRepository extends Repository<QuringWorkflow, String> {

    QuringWorkflow save(QuringWorkflow workflow);

    Optional<QuringWorkflow> findById(String workflowId);

    List<QuringWorkflow> findAllById(Iterable<String> workflowIds);

    @Query("SELECT COALESCE(MAX(w.workflowSeq), 0) FROM QuringWorkflow w WHERE w.sessionId = :id")
    int maxWorkflowSeq(@Param("id") String sessionId);

    List<QuringWorkflow> findBySessionId(String sessionId);

    Optional<QuringWorkflow> findFirstBySessionIdAndWorkflowTypeOrderByWorkflowSeqDesc(String sessionId, String workflowType);

    /**
     * 모델이 받은 메시지를 남기지 않은 에이전트의 Workflow — 자기 기록을 쥐는 오케스트레이터가 돌린 턴이다. 순서대로. 돌린 인스턴스가 없는
     * 것은 다른 제품에서 가져온 턴이라 빠진다: 맥락에 올 것은 가져올 때 이미 메시지로 적혔다.
     */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowType = :type"
            + " AND w.ownerInstance IS NOT NULL AND NOT EXISTS ("
            + "SELECT n.nodeId FROM QuringNode n WHERE n.workflowId = w.workflowId AND n.nodeName IN :names)"
            + " ORDER BY w.workflowSeq")
    List<QuringWorkflow> findWithoutNodes(@Param("id") String sessionId, @Param("type") String type,
                                          @Param("names") Collection<String> names);

    /** 질문 고치기로 물러난 Workflow — 통째로든 질문만 남기고든. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.retractedAt IS NOT NULL")
    List<QuringWorkflow> findRetracted(@Param("id") String sessionId);

    @Query("SELECT COUNT(w) FROM QuringWorkflow w WHERE w.sessionId = :id AND w.retractedAt IS NOT NULL")
    long countRetracted(@Param("id") String sessionId);

    /** 사람이 친 말로 연 턴이 끝났거나 시스템이 말한 가장 나중 때. 없으면 null. */
    @Query("SELECT MAX(w.workflowEnd) FROM QuringWorkflow w WHERE w.sessionId = :id AND w.retractedAt IS NULL"
            + " AND w.parentWorkflowId IS NULL AND (w.workflowType = 'NOTICE' OR w.workflowType = 'AGENT'"
            + " AND w.triggerId IS NULL AND w.startedBy IS NULL)")
    LocalDateTime lastSaidToOwner(@Param("id") String sessionId);

    /** Session 의 가장 나중 에이전트 실행 — 에이전트를 부르지 않은 말(POSTED)은 건너뛴다. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowType = 'AGENT' AND w.workflowSeq = "
            + "(SELECT MAX(l.workflowSeq) FROM QuringWorkflow l WHERE l.sessionId = :id AND l.workflowType = 'AGENT')")
    Optional<QuringWorkflow> findLastRun(@Param("id") String sessionId);

    // 끊긴 것으로 바꿀 Workflow 의 후보 — 소유자가 비어 있는 Workflow(소유 프로세스를 모르는 기록)는 건드리지 않는다. 판정은 DB 의 시각이다.
    String ORPHANED = " w.workflowStatus = 'running' AND w.ownerInstance IS NOT NULL AND NOT EXISTS (SELECT 1 FROM"
            + " QuringInstance i WHERE i.instanceId = w.ownerInstance AND i.bootId = w.ownerBootId"
            + " AND i.seenAt >= current_timestamp - (:staleSeconds) second)";

    /** 도는 중인데 소유자 쌍이 살아 있지 않은 Workflow. */
    @Query("SELECT w FROM QuringWorkflow w WHERE" + ORPHANED)
    List<QuringWorkflow> orphaned(@Param("staleSeconds") long staleSeconds);

    /** {@link #orphaned} 를 한 Session 으로 좁힌 것 — 사람의 다음 말이 이어 열 때 그 Session 만 바로 거둔다. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :sessionId AND" + ORPHANED)
    List<QuringWorkflow> orphanedOf(@Param("sessionId") String sessionId, @Param("staleSeconds") long staleSeconds);

    /** 살아 있는 프로세스가 돌리는 그 Session 의 턴, 나중 것부터. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :sessionId AND w.workflowStatus = 'running'"
            + " AND w.parentWorkflowId IS NULL AND EXISTS (SELECT 1 FROM QuringInstance i WHERE"
            + " i.instanceId = w.ownerInstance AND i.bootId = w.ownerBootId"
            + " AND i.seenAt >= current_timestamp - (:staleSeconds) second) ORDER BY w.workflowSeq DESC")
    List<QuringWorkflow> runningOf(@Param("sessionId") String sessionId, @Param("staleSeconds") long staleSeconds);

    @Query("SELECT COUNT(w) FROM QuringWorkflow w WHERE w.workflowStatus = 'running' AND w.parentWorkflowId IS NULL"
            + " AND w.ownerInstance = :instanceId AND w.ownerBootId = :bootId")
    long countRunningOf(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 그 프로세스가 돌리는 턴마다 {@code [일으킨 사람, 대화를 만든 사람]} — 어느 쪽도 null 일 수 있다. */
    @Query("SELECT DISTINCT w.userId, s.userId FROM QuringWorkflow w, QuringSession s WHERE s.sessionId = w.sessionId"
            + " AND w.workflowStatus = 'running' AND w.ownerInstance = :instanceId AND w.ownerBootId = :bootId")
    List<Object[]> peopleRunningOf(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 같은 이름의 이전 boot 가 돌리던 Workflow — 이름을 운영자가 정한 배포가 뜨자마자 끝낸다. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.workflowStatus = 'running' AND w.ownerInstance = :instanceId"
            + " AND w.ownerBootId <> :bootId")
    List<QuringWorkflow> earlierBoots(@Param("instanceId") String instanceId, @Param("bootId") String bootId);

    /** 도는 Workflow 하나를 끊긴 것으로 바꾼다 — 다른 인스턴스가 먼저 바꿨거나 끝났거나, 주인이 그 프로세스가 아니게 됐으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.workflowStatus = 'interrupted', w.workflowEnd = :now,"
            + " w.interruptedReason = :reason WHERE w.workflowId = :id AND w.workflowStatus = 'running'"
            + " AND w.ownerInstance = :instanceId AND w.ownerBootId = :bootId")
    int interruptRunning(@Param("id") String workflowId, @Param("instanceId") String instanceId,
                         @Param("bootId") String bootId, @Param("now") LocalDateTime now,
                         @Param("reason") String reason);

    /**
     * 그 프로세스가 이 Workflow 의 주인이면 1 이고, 트랜잭션이 끝날 때까지 주인이 바뀌지 않게 줄을 잠근다. 값은 바꾸지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.ownerInstance = :instanceId WHERE w.workflowId = :id"
            + " AND w.ownerInstance = :instanceId AND w.ownerBootId = :bootId")
    int holdAsOwner(@Param("id") String workflowId, @Param("instanceId") String instanceId,
                    @Param("bootId") String bootId);

    /** {@link #holdAsOwner} 와 같고, 기록이 담은 자리를 함께 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.orchestratorLife = :life, w.orchestratorTurn = :turn, w.orchestratorSeq = :seq"
            + " WHERE w.workflowId = :id AND w.ownerInstance = :instanceId AND w.ownerBootId = :bootId")
    int holdAsOwnerAt(@Param("id") String workflowId, @Param("instanceId") String instanceId,
                      @Param("bootId") String bootId, @Param("life") String life, @Param("turn") String turn,
                      @Param("seq") long seq);

    /** 그 Session 의 턴들이 담은 자리, 나중 턴부터 — 번호로 읽지 않은 턴은 빠진다. */
    @Query("SELECT new com.daquv.quviagent.adapter.EventPosition(w.orchestratorLife, w.orchestratorTurn, w.orchestratorSeq)"
            + " FROM QuringWorkflow w WHERE w.sessionId = :id AND w.orchestratorSeq IS NOT NULL ORDER BY w.workflowSeq DESC")
    List<EventPosition> positions(@Param("id") String sessionId, Pageable page);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.workflowStatus = :status WHERE w.workflowId = :id"
            + " AND (w.workflowStatus IS NULL OR w.workflowStatus <> 'interrupted')")
    int markUnlessCut(@Param("id") String workflowId, @Param("status") String status);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.workflowStatus = :status, w.workflowEnd = :now, w.interruptedReason = NULL"
            + " WHERE w.workflowId = :id")
    int end(@Param("id") String workflowId, @Param("status") String status, @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.workflowStatus = :status, w.workflowEnd = :now, w.interruptedReason = NULL"
            + " WHERE w.workflowId = :id AND (w.workflowStatus IS NULL OR w.workflowStatus <> 'interrupted')")
    int endUnlessCut(@Param("id") String workflowId, @Param("status") String status, @Param("now") LocalDateTime now);

    @Query("SELECT count(w) > 0 FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowSeq > :seq"
            + " AND w.startedBy = :startedBy")
    boolean continuedAfter(@Param("id") String sessionId, @Param("seq") int seq, @Param("startedBy") String startedBy);

    /** 사람이 그 Session 의 도는 턴을 멈추라 했다 — 멈추기 전에 프로세스가 죽어도 그 턴은 사람이 멈춘 것이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.interruptedReason = :reason WHERE w.sessionId = :id"
            + " AND w.workflowStatus = 'running'")
    int noteStopRequested(@Param("id") String sessionId, @Param("reason") String reason);

    // 이어 갈 수 있는 끊긴 턴 — 그 뒤에 에이전트 턴도, 같은 사람의 말도 없다. 늦은 heartbeat 로 잘못 끊긴 것으로 적힌 턴은 소유자가 다시
    // 살아 있으면 아직 도는 중이라 뺀다.
    String CONTINUABLE = "SELECT w FROM QuringWorkflow w, QuringSession s WHERE s.sessionId = w.sessionId"
            + " AND s.deletedAt IS NULL AND s.unlistedFor IS NULL AND s.agentsClosedAt IS NULL"
            + " AND w.workflowType = 'AGENT' AND w.parentWorkflowId IS NULL AND w.workflowStatus = 'interrupted'"
            + " AND w.interruptedReason IN ('owner_lost', 'restarted') AND w.retractedAt IS NULL"
            + " AND w.userId IS NOT NULL AND w.workflowEnd >= :since"
            + " AND NOT EXISTS (SELECT 1 FROM QuringWorkflow l WHERE l.sessionId = w.sessionId"
            + " AND l.workflowSeq > w.workflowSeq AND (l.workflowType = 'AGENT' AND l.parentWorkflowId IS NULL"
            + " OR l.workflowType = 'POSTED' AND l.userId = w.userId))"
            + " AND NOT EXISTS (SELECT 1 FROM QuringInstance i WHERE i.instanceId = w.ownerInstance"
            + " AND i.bootId = w.ownerBootId AND i.seenAt >= current_timestamp - (:staleSeconds) second)";

    @Query(CONTINUABLE + " ORDER BY w.workflowEnd, w.workflowId")
    List<QuringWorkflow> continuable(@Param("since") LocalDateTime since, @Param("staleSeconds") long staleSeconds);

    @Query(CONTINUABLE + " AND w.sessionId = :id")
    List<QuringWorkflow> continuableOf(@Param("id") String sessionId, @Param("since") LocalDateTime since,
                                       @Param("staleSeconds") long staleSeconds);

    /** 그 자리 뒤에 선 맨 위 에이전트 턴, 선 차례대로. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowSeq > :seq"
            + " AND w.workflowType = 'AGENT' AND w.parentWorkflowId IS NULL ORDER BY w.workflowSeq")
    List<QuringWorkflow> runsAfter(@Param("id") String sessionId, @Param("seq") int seq, Pageable page);

    /** Session 의 가장 나중 에이전트 실행. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowType = 'AGENT'"
            + " ORDER BY w.workflowSeq DESC")
    List<QuringWorkflow> latestRuns(@Param("id") String sessionId, Pageable page);

    /** 도는 에이전트 실행이 있는 Session 만. */
    @Query("SELECT DISTINCT w.sessionId FROM QuringWorkflow w WHERE w.sessionId IN :ids AND w.workflowType = 'AGENT'"
            + " AND w.workflowStatus = 'running'")
    List<String> runningIn(@Param("ids") Collection<String> sessionIds);

    /** {@code person} 이 일으킨 것만의 {@link #latestRuns}. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowType = 'AGENT'"
            + " AND w.userId = :person ORDER BY w.workflowSeq DESC")
    List<QuringWorkflow> latestRunsOf(@Param("id") String sessionId, @Param("person") String person, Pageable page);

    @Query("SELECT DISTINCT w.sessionId FROM QuringWorkflow w WHERE w.sessionId IN :ids AND w.workflowSeq = 1"
            + " AND w.triggerId IS NOT NULL")
    List<String> openedByTrigger(@Param("ids") Collection<String> sessionIds);

    /** 물러나지 않은 맨 위 Workflow 가운데 차례가 {@code before} 앞인 것, 나중 것부터 — 에이전트를 부르지 않은 말도 든다. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.parentWorkflowId IS NULL"
            + " AND w.retractedAt IS NULL AND w.workflowSeq < :before ORDER BY w.workflowSeq DESC")
    List<QuringWorkflow> turnsBefore(@Param("id") String sessionId, @Param("before") int before, Pageable page);

    /** 방의 한 쪽에 설 줄 — {@link #turnsBefore} 에 도는 턴에 보탠 말의 자리를 더한 것. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id"
            + " AND (w.parentWorkflowId IS NULL OR w.workflowType = 'JOINED')"
            + " AND w.retractedAt IS NULL AND w.workflowSeq < :before ORDER BY w.workflowSeq DESC")
    List<QuringWorkflow> placesBefore(@Param("id") String sessionId, @Param("before") int before, Pageable page);

    /** {@code at} 에 서 있던 에이전트 턴 — 그때까지 선 것을 나중 것부터. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.parentWorkflowId IS NULL"
            + " AND w.workflowType = 'AGENT' AND w.workflowStart <= :at ORDER BY w.workflowSeq DESC")
    List<QuringWorkflow> turnsStartedBy(@Param("id") String sessionId, @Param("at") LocalDateTime at, Pageable page);

    // Workflow 의 범위는 시작할 때, 답의 범위는 답을 쓸 때 정해진다 — 도는 사이 사람이 늘면 Session 전체의 Workflow 라도 답은 요청자만 본다.
    String SEEN_ANSWER = " w.workflowType = 'AGENT' AND w.workflowStatus = 'completed' AND w.workflowEnd IS NOT NULL"
            + " AND (w.userId = :person OR (w.visibility IS NULL OR w.visibility = 'session')"
            + " AND NOT EXISTS (SELECT 1 FROM QuringEvent h WHERE h.workflowId = w.workflowId"
            + " AND h.eventType = 'message.completed' AND h.visibility <> 'session'))"
            + " AND (w.startedBy IS NULL OR w.startedBy <> 'report' OR NOT EXISTS (SELECT 1 FROM QuringNode n"
            + " WHERE n.workflowId = w.workflowId AND n.nodeName = '" + DbWorkflowLog.QUIET_NODE + "'))";

    /**
     * Session 마다 {@code person} 에게 보이는 마지막 에이전트 답이 끝난 때 — 끝난 에이전트 Workflow 가운데 Session 전체에 보이는 것과
     * 그 사람이 일으킨 것만. 사람의 말(POSTED)과 할 말 없이 끝난 턴은 세지 않는다.
     */
    @Query("SELECT w.sessionId, MAX(w.workflowEnd) FROM QuringWorkflow w WHERE w.sessionId IN :ids AND" + SEEN_ANSWER
            + " GROUP BY w.sessionId")
    List<Object[]> answeredAt(@Param("ids") Collection<String> sessionIds, @Param("person") String person);

    /**
     * {@code after} 뒤에 그 Session 을 {@code person} 에게 읽지 않음으로 만든 것 — {@link #answeredAt} 이 세는 답과 {@link #saidAt} 이 세는
     * 말, 먼저 끝난 것부터.
     */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowEnd > :after AND (" + SEEN_ANSWER
            + " OR w.workflowType = 'NOTICE' AND w.startedBy = 'call' AND w.userId = :person)"
            + " ORDER BY w.workflowEnd, w.workflowSeq")
    List<QuringWorkflow> unreadSince(@Param("id") String sessionId, @Param("person") String person,
                                     @Param("after") LocalDateTime after);

    /** Session 마다 {@code person} 의 트리거가 연 턴의 마지막 답이 끝난 때. */
    @Query("SELECT w.sessionId, MAX(w.workflowEnd) FROM QuringWorkflow w WHERE w.sessionId IN :ids"
            + " AND w.workflowType = 'AGENT' AND w.workflowStatus = 'completed' AND w.triggerId IS NOT NULL"
            + " AND w.userId = :person GROUP BY w.sessionId")
    List<Object[]> triggerAnsweredAt(@Param("ids") Collection<String> sessionIds, @Param("person") String person);

    /** Session 마다 에이전트가 CallHuman 으로, 또는 시스템이 트리거를 두고 {@code person} 에게 한 마지막 말이 선 때. */
    @Query("SELECT w.sessionId, MAX(w.workflowEnd) FROM QuringWorkflow w WHERE w.sessionId IN :ids"
            + " AND w.workflowType = 'NOTICE' AND w.startedBy = 'call' AND w.userId = :person GROUP BY w.sessionId")
    List<Object[]> saidAt(@Param("ids") Collection<String> sessionIds, @Param("person") String person);

    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND w.workflowType = 'NOTICE'"
            + " AND w.startedBy = 'call' AND w.userId = :person AND w.workflowEnd > :since ORDER BY w.workflowSeq DESC")
    List<QuringWorkflow> saidSince(@Param("id") String sessionId, @Param("person") String person,
                                   @Param("since") LocalDateTime since, Pageable page);

    // 참가자 줄이 없는 옛 Session 은 만든 사람만의 것이고 읽음 표시도 없다.
    String LISTED_OF_OWNER = " s.sessionId = w.sessionId AND s.deletedAt IS NULL AND s.unlistedFor IS NULL"
            + " AND s.roomKind IS NULL AND (EXISTS (SELECT 1 FROM QuringSessionMember m WHERE m.sessionId = s.sessionId"
            + " AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL)"
            + " OR s.userId = :person AND NOT EXISTS (SELECT 1 FROM QuringSessionMember x"
            + " WHERE x.sessionId = s.sessionId))";

    /**
     * 그 사람의 트리거가 한 말이 읽음 표시 뒤에 온 대화 — 트리거가 연 턴의 끝난 답과, 트리거가 실패했거나 꺼졌다는 시스템의 말.
     * {@code [session id, 가장 나중 때]}.
     */
    @Query("SELECT w.sessionId, MAX(w.workflowEnd) FROM QuringWorkflow w, QuringSession s WHERE" + LISTED_OF_OWNER
            + " AND w.userId = :person AND w.triggerId IS NOT NULL AND w.retractedAt IS NULL"
            + " AND (w.workflowType = 'NOTICE' OR w.workflowType = 'AGENT' AND w.workflowStatus = 'completed')"
            + " AND w.workflowEnd IS NOT NULL AND NOT EXISTS (SELECT 1 FROM QuringSessionMember r"
            + " WHERE r.sessionId = w.sessionId AND r.memberId = :person AND r.readAt >= w.workflowEnd)"
            + " GROUP BY w.sessionId")
    List<Object[]> triggerWordsToCheck(@Param("person") String person);

    /** 그 트리거의 턴이나 시스템의 말이 있는 그 사람의 대화, 나중 것부터. */
    @Query("SELECT w.sessionId FROM QuringWorkflow w, QuringSession s WHERE" + LISTED_OF_OWNER
            + " AND w.userId = :person AND w.triggerId = :triggerId ORDER BY w.workflowStart DESC, w.workflowId")
    List<String> sessionsOfTrigger(@Param("person") String person, @Param("triggerId") Long triggerId, Pageable page);

    /** Session 마다 {@code person} 에게 보이는 가장 나중 에이전트 턴 — 보이는 판정은 {@link #answeredAt} 과 같고 물러난 것은 뺀다. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId IN :ids AND w.workflowType = 'AGENT'"
            + " AND w.workflowSeq = (SELECT MAX(l.workflowSeq) FROM QuringWorkflow l WHERE l.sessionId = w.sessionId"
            + " AND l.workflowType = 'AGENT' AND l.parentWorkflowId IS NULL AND l.retractedAt IS NULL"
            + " AND (l.visibility IS NULL OR l.visibility = 'session' OR l.userId = :person))")
    List<QuringWorkflow> lastTurns(@Param("ids") Collection<String> sessionIds, @Param("person") String person);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.analysisIntent = :intent WHERE w.workflowId = :id")
    int recordAnalysisIntent(@Param("id") String workflowId, @Param("intent") String intent);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.failureCategory = :kind WHERE w.workflowId = :id")
    int recordFailureCategory(@Param("id") String workflowId, @Param("kind") String kind);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.starterRating = :rating WHERE w.workflowId = :id")
    int recordStarterRating(@Param("id") String workflowId, @Param("rating") String rating);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.analysisIntent = :intent WHERE w.workflowId = :id"
            + " AND w.analysisIntent IS NULL")
    int recordAnalysisIntentOnce(@Param("id") String workflowId, @Param("intent") String intent);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.starterRating = :rating WHERE w.workflowId = :id"
            + " AND w.starterRating IS NULL")
    int recordStarterRatingOnce(@Param("id") String workflowId, @Param("rating") String rating);

    /**
     * 사람의 끝난 턴 — 지워지지 않은, 사람의 목록에 서는, 에이전트가 읽는 대화의, 물러나지 않은 맨 위 에이전트 Workflow 가운데 일으킨 사람이 있고
     * 트리거도 기본 채팅도 열지 않은 것. {@code [workflow id, session id, user id, Universe, 상태, 시작, 끝, analysis intent, 시작 질문 평가, 방의 종류]}.
     */
    String PERSON_TURN = "SELECT w.workflowId, w.sessionId, w.userId, s.universeId, w.workflowStatus, w.workflowStart,"
            + " w.workflowEnd, w.analysisIntent, w.starterRating, s.roomKind FROM QuringWorkflow w, QuringSession s"
            + " WHERE s.sessionId = w.sessionId AND s.deletedAt IS NULL AND s.unlistedFor IS NULL"
            + " AND s.agentsClosedAt IS NULL"
            + " AND w.workflowType = 'AGENT' AND w.parentWorkflowId IS NULL AND w.retractedAt IS NULL"
            + " AND w.userId IS NOT NULL AND w.triggerId IS NULL AND w.startedBy IS NULL"
            + " AND w.workflowEnd IS NOT NULL";

    @Query(PERSON_TURN + " AND w.workflowId = :id")
    List<Object[]> personTurn(@Param("id") String workflowId);

    /** {@link #PERSON_TURN} 가운데 그 Universe 에서 {@code (after, upTo]} 에 끝난 것, 끝난 차례대로. */
    @Query(PERSON_TURN + " AND s.universeId = :universeId AND w.workflowStatus IN :statuses"
            + " AND w.workflowEnd > :after AND w.workflowEnd <= :upTo ORDER BY w.workflowEnd, w.workflowId")
    List<Object[]> personTurnsInUniverse(@Param("universeId") Long universeId,
                                         @Param("statuses") Collection<String> statuses,
                                         @Param("after") LocalDateTime after, @Param("upTo") LocalDateTime upTo,
                                         Pageable page);

    /** {@link #PERSON_TURN} 가운데 그 사람이 일으켜 {@code (after, upTo]} 에 끝난 것, 끝난 차례대로 — 어느 Universe 이든. */
    @Query(PERSON_TURN + " AND w.userId = :userId AND w.workflowStatus IN :statuses"
            + " AND w.workflowEnd > :after AND w.workflowEnd <= :upTo ORDER BY w.workflowEnd, w.workflowId")
    List<Object[]> personTurnsOf(@Param("userId") String userId, @Param("statuses") Collection<String> statuses,
                                 @Param("after") LocalDateTime after, @Param("upTo") LocalDateTime upTo,
                                 Pageable page);

    @Query("SELECT w FROM QuringWorkflow w WHERE w.workflowId IN :ids")
    List<QuringWorkflow> findAllIn(@Param("ids") Collection<String> workflowIds);

    /**
     * 그 Universe 에서 {@code after} 뒤에 끝난 사람의 턴 — 지워지지 않은, 사람의 목록에 서는 대화의, 물러나지 않은 맨 위 에이전트
     * Workflow 가운데 일으킨 사람이 있는 것. {@code [workflow id, session id, user id, 시작, 끝]}.
     */
    @Query("SELECT w.workflowId, w.sessionId, w.userId, w.workflowStart, w.workflowEnd FROM QuringWorkflow w,"
            + " QuringSession s WHERE s.sessionId = w.sessionId AND s.universeId = :universeId AND s.deletedAt IS NULL"
            + " AND s.unlistedFor IS NULL"
            + " AND w.workflowType = 'AGENT' AND w.parentWorkflowId IS NULL AND w.workflowStatus = 'completed'"
            + " AND w.retractedAt IS NULL AND w.userId IS NOT NULL AND w.startedBy IS NULL AND w.workflowEnd > :after")
    List<Object[]> finishedTurns(@Param("universeId") Long universeId, @Param("after") LocalDateTime after);

    /**
     * 그 Universe 에서 {@code after} 뒤에 끝난 사람의 턴 — 어떻게 끝났든, 물러났든. 지워지지 않은, 사람의 목록에 서는 대화의 맨 위
     * 에이전트 Workflow 가운데 일으킨 사람이 있는 것. {@code [workflow id, session id, user id, 상태, 시작, 물러난 때, 시작 질문 평가]}.
     */
    @Query("SELECT w.workflowId, w.sessionId, w.userId, w.workflowStatus, w.workflowStart, w.retractedAt,"
            + " w.starterRating FROM QuringWorkflow w, QuringSession s WHERE s.sessionId = w.sessionId"
            + " AND s.universeId = :universeId AND s.deletedAt IS NULL AND s.unlistedFor IS NULL"
            + " AND w.workflowType = 'AGENT'"
            + " AND w.parentWorkflowId IS NULL AND w.userId IS NOT NULL AND w.startedBy IS NULL AND w.workflowEnd > :after"
            + " ORDER BY w.workflowStart, w.workflowId")
    List<Object[]> endedTurns(@Param("universeId") Long universeId, @Param("after") LocalDateTime after);

    // 방에서 사람이 한 말이 든 Workflow — 에이전트를 부른 말은 AGENT 행에, 도는 턴에 보탠 말의 자리는 JOINED 행에 있다.
    String WORDS = " (w.workflowType IN ('POSTED', 'AGENT') AND w.parentWorkflowId IS NULL OR w.workflowType = 'JOINED')"
            + " AND w.recalledAt IS NULL AND w.retractedAt IS NULL";

    // 그 가운데 남이 한 말 — 말한 사람만 보는 말(앱의 알림)만 든 줄은 빠진다.
    String OTHERS_WORDS = WORDS + " AND w.userId <> :person"
            + " AND (w.workflowType <> 'JOINED' OR w.visibility IS NULL OR w.visibility = 'session')"
            + " AND (NOT EXISTS (SELECT 1 FROM QuringEvent h WHERE h.workflowId = w.workflowId"
            + " AND h.eventType = 'message.completed' AND h.visibility = 'requester')"
            + " OR EXISTS (SELECT 1 FROM QuringEvent v WHERE v.workflowId = w.workflowId"
            + " AND v.eventType = 'message.completed' AND (v.visibility IS NULL OR v.visibility = 'session')))";

    /** 방마다 {@code person} 이 읽지 않은 남의 말 수 — {@code [session id, 수]}. 없는 방은 빠진다. */
    @Query("SELECT w.sessionId, COUNT(w) FROM QuringWorkflow w, QuringSessionMember m"
            + " WHERE m.sessionId = w.sessionId AND m.memberId = :person AND w.sessionId IN :ids AND" + OTHERS_WORDS
            + " AND w.workflowSeq > COALESCE(m.readSeq, 0)"
            + " AND w.workflowSeq > COALESCE(m.joinedSeq, 0) GROUP BY w.sessionId")
    List<Object[]> unreadWords(@Param("ids") Collection<String> sessionIds, @Param("person") String person);

    /**
     * 그 사람이 지금 참가한 방 가운데 읽지 않은 남의 말이 있는 것 — {@code [session id, 가장 나중 말의 때]}. 안 읽음은 {@link #unreadWords} 와
     * 같다. 공지방이 따르는 Group 은 여기서 보지 않는다.
     */
    @Query("SELECT w.sessionId, MAX(w.workflowStart) FROM QuringWorkflow w, QuringSessionMember m, QuringSession s"
            + " WHERE m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL AND s.sessionId = m.sessionId"
            + " AND s.roomKind IS NOT NULL AND s.deletedAt IS NULL AND w.sessionId = s.sessionId AND" + OTHERS_WORDS
            + " AND w.workflowSeq > COALESCE(m.readSeq, 0)"
            + " AND w.workflowSeq > COALESCE(m.joinedSeq, 0) GROUP BY w.sessionId")
    List<Object[]> roomWordsToCheck(@Param("person") String person);

    /**
     * {@link #roomWordsToCheck} 의 안 읽은 말 가운데 저장된 글이 {@code pattern} 에 맞거나 여러 조각이라 조각만으로는 모르는 것 —
     * {@code [workflow id, session id, 글을 가진 workflow id]}. 보탠 말의 글은 그 턴이 가진다.
     */
    @Query("SELECT DISTINCT w.workflowId, w.sessionId, p.entityId FROM QuringTextStore p, QuringWorkflow w,"
            + " QuringSessionMember m, QuringSession s WHERE p.entityType = 'workflow'"
            + " AND p.entityId = COALESCE(w.parentWorkflowId, w.workflowId)"
            + " AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL AND s.sessionId = m.sessionId"
            + " AND s.roomKind IS NOT NULL AND s.deletedAt IS NULL AND w.sessionId = s.sessionId AND" + OTHERS_WORDS
            + " AND w.workflowSeq > COALESCE(m.readSeq, 0)"
            + " AND w.workflowSeq > COALESCE(m.joinedSeq, 0) AND (LOWER(p.content) LIKE :pattern ESCAPE '!' OR p.seq = 1)")
    List<Object[]> unreadWordsLike(@Param("person") String person, @Param("pattern") String pattern);

    /** 그 방에서 {@code after} 뒤에 선 남의 말, 먼저 온 것부터. 회수한 말은 없다. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId = :id AND" + OTHERS_WORDS
            + " AND w.workflowSeq > :after ORDER BY w.workflowSeq")
    List<QuringWorkflow> othersWordsAfter(@Param("id") String sessionId, @Param("person") String person,
                                          @Param("after") int after, Pageable page);

    /** 그 방에서 그 사람이 마지막으로 말한 차례. 한 말이 없으면 null. */
    @Query("SELECT MAX(w.workflowSeq) FROM QuringWorkflow w WHERE w.sessionId = :id AND w.userId = :person"
            + " AND (w.workflowType IN ('POSTED', 'AGENT') AND w.parentWorkflowId IS NULL OR w.workflowType = 'JOINED')")
    Integer lastWordsOf(@Param("id") String sessionId, @Param("person") String person);

    /** 그 방의 마지막 차례. 아무것도 없으면 null. */
    @Query("SELECT MAX(w.workflowSeq) FROM QuringWorkflow w WHERE w.sessionId = :id")
    Integer lastSeq(@Param("id") String sessionId);

    /** 방마다 {@code person} 에게 보이는 마지막 말의 Workflow — 회수한 말도 든다. 공유한 답은 보이는 것이다. */
    @Query("SELECT w FROM QuringWorkflow w WHERE w.sessionId IN :ids AND w.workflowType IN ('POSTED', 'AGENT', 'JOINED')"
            + " AND w.workflowSeq = (SELECT MAX(l.workflowSeq) FROM QuringWorkflow l WHERE l.sessionId = w.sessionId"
            + " AND l.workflowType IN ('POSTED', 'AGENT', 'JOINED') AND (l.userId = :person"
            + " OR (l.workflowType <> 'JOINED' OR l.visibility IS NULL OR l.visibility = 'session')"
            + " AND (NOT EXISTS (SELECT 1 FROM QuringEvent h WHERE h.workflowId = l.workflowId"
            + " AND h.eventType = 'message.completed' AND h.visibility = 'requester')"
            + " OR EXISTS (SELECT 1 FROM QuringEvent v WHERE v.workflowId = l.workflowId"
            + " AND v.eventType IN ('message.completed', 'message.shared')"
            + " AND (v.visibility IS NULL OR v.visibility = 'session')))))")
    List<QuringWorkflow> lastWords(@Param("ids") Collection<String> sessionIds, @Param("person") String person);

    /**
     * 그 사람이 참가한 방의 말 가운데 저장된 글이 {@code pattern} 에 맞거나 여러 조각이라 조각만으로는 모르는 것, 나중 것부터 —
     * {@code [workflow id, session id, 때]}. 회수한 말은 없다.
     *
     * @param everyRoom 1 이면 모든 방, 0 이면 에이전트가 읽는 방만
     */
    @Query("SELECT DISTINCT w.workflowId, w.sessionId, w.workflowStart FROM QuringTextStore p, QuringWorkflow w,"
            + " QuringSession s, QuringSessionMember m WHERE p.entityType = 'workflow' AND p.entityId = w.workflowId"
            + " AND s.sessionId = w.sessionId AND s.roomKind IS NOT NULL AND s.deletedAt IS NULL"
            + " AND (:everyRoom = 1 OR s.agentsClosedAt IS NULL)"
            + " AND m.sessionId = s.sessionId AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL AND"
            + WORDS + " AND (LOWER(p.content) LIKE :pattern ESCAPE '!' OR p.seq = 1)"
            + " ORDER BY w.workflowStart DESC, w.workflowId")
    List<Object[]> findWords(@Param("person") String person, @Param("pattern") String pattern,
                             @Param("everyRoom") int everyRoom, Pageable page);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.replyToId = :original WHERE w.workflowId = :id")
    int markReply(@Param("id") String workflowId, @Param("original") String messageId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.editedAt = :at WHERE w.workflowId = :id AND w.recalledAt IS NULL")
    int markEdited(@Param("id") String workflowId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringWorkflow w SET w.recalledAt = :at WHERE w.workflowId = :id AND w.recalledAt IS NULL")
    int markRecalled(@Param("id") String workflowId, @Param("at") LocalDateTime at);
}
