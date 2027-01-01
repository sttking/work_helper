package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringEventRepository extends Repository<QuringEvent, String> {

    // 사건이 {@code :viewer} 에게 보이는가 — 사건의 범위는 낼 때 정해져 바뀌지 않는다.
    String VISIBLE = " AND (e.visibility IS NULL OR e.visibility = 'session' OR EXISTS (SELECT 1 FROM QuringWorkflow w"
            + " WHERE w.workflowId = e.workflowId AND w.userId = :viewer))";
    // 말·Node 가 지금 {@code :viewer} 에게 보이는가 — 처음 사건의 범위에 더해, 공유된 답과 결과 표는 모두에게 보인다.
    String VISIBLE_NOW = " AND (e.visibility IS NULL OR e.visibility = 'session' OR EXISTS (SELECT 1 FROM QuringWorkflow w"
            + " WHERE w.workflowId = e.workflowId AND w.userId = :viewer) OR EXISTS (SELECT 1 FROM QuringEvent x"
            + " WHERE x.sessionId = e.sessionId AND x.workflowId = e.workflowId AND x.targetId = e.targetId"
            + " AND x.eventType IN ('message.shared', 'node.shared')))";

    QuringEvent save(QuringEvent event);

    @Query("SELECT MAX(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId")
    Long maxEventNo(@Param("sessionId") String sessionId);

    /** 도는 Workflow 의 주인이 아닌 쪽도 쓰는 번호 — 에이전트를 부르지 않은 말·시스템의 말, 공유와 물린 자리의 가장 큰 번호. */
    @Query("SELECT MAX(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId"
            + " AND (e.eventType IN ('message.shared', 'node.shared', 'messages.retracted') OR EXISTS (SELECT 1 FROM QuringWorkflow w"
            + " WHERE w.workflowId = e.workflowId AND w.workflowType IN ('POSTED', 'NOTICE')))")
    Long maxPostedEventNo(@Param("sessionId") String sessionId);

    /** Session 마다 {@code [Session id, 가장 큰 번호]} — Session 수와 상관없이 질의 하나다. */
    @Query("SELECT e.sessionId, MAX(e.eventNo) FROM QuringEvent e WHERE e.sessionId IN :ids GROUP BY e.sessionId")
    List<Object[]> eventHeads(@Param("ids") Collection<String> sessionIds);

    /** 번호가 {@code after} 보다 크고 {@code viewer} 에게 보이는 사건을 번호 순서대로. */
    @Query("SELECT e FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.eventNo > :after" + VISIBLE
            + " ORDER BY e.eventNo")
    List<QuringEvent> findVisibleAfter(@Param("sessionId") String sessionId, @Param("after") long after,
                                         @Param("viewer") String viewer);

    /** {@code from} 번부터 {@code upTo} 번까지(둘 다 든다) {@code viewer} 에게 보이는 사건을 번호 순서대로. */
    @Query("SELECT e FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.eventNo >= :from AND e.eventNo <= :upTo"
            + VISIBLE + " ORDER BY e.eventNo")
    List<QuringEvent> findVisibleBetween(@Param("sessionId") String sessionId, @Param("from") long from,
                                         @Param("upTo") long upTo, @Param("viewer") String viewer);

    /** {@code upTo} 번까지에서 {@code viewer} 에게 보이는 사건을 나중 것부터 — {@code [번호, workflow id]}. */
    @Query("SELECT e.eventNo, e.workflowId FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.eventNo <= :upTo"
            + VISIBLE + " ORDER BY e.eventNo DESC")
    List<Object[]> latestVisible(@Param("sessionId") String sessionId, @Param("upTo") long upTo,
                                 @Param("viewer") String viewer, Pageable page);

    /** 그 턴마다 {@code viewer} 에게 보이는 처음 사건의 번호. */
    @Query("SELECT MIN(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.workflowId IN :workflowIds"
            + VISIBLE + " GROUP BY e.workflowId")
    List<Long> turnStarts(@Param("sessionId") String sessionId, @Param("workflowIds") Collection<String> workflowIds,
                          @Param("viewer") String viewer);

    /** 지금 도는 턴 가운데 {@code viewer} 에게 보이는 가장 앞선 사건의 번호. 도는 턴이 없으면 null. */
    @Query("SELECT MIN(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.workflowId IN (SELECT r.workflowId"
            + " FROM QuringWorkflow r WHERE r.sessionId = :sessionId AND r.workflowStatus = 'running')" + VISIBLE)
    Long firstOfRunning(@Param("sessionId") String sessionId, @Param("viewer") String viewer);

    /** {@code viewer} 에게 보이는 사건의 번호를 앞에서부터 — {@code page} 가 몇 번째인지 고른다. */
    @Query("SELECT e.eventNo FROM QuringEvent e WHERE e.sessionId = :sessionId" + VISIBLE + " ORDER BY e.eventNo")
    List<Long> visibleEventNos(@Param("sessionId") String sessionId, @Param("viewer") String viewer, Pageable page);

    /** {@code before} 번보다 앞에서 {@code viewer} 에게 보이는 사건의 수. */
    @Query("SELECT COUNT(e) FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.eventNo < :before" + VISIBLE)
    long countVisible(@Param("sessionId") String sessionId, @Param("before") long before,
                      @Param("viewer") String viewer);

    /**
     * 처음 사건(시작·완료 중 앞선 것)이 {@code position} 앞이고 지금 {@code viewer} 에게 보이는 말·Node 를 가까운 것부터 —
     * {@code [workflow id, target id, 처음 사건의 번호]}.
     */
    @Query("SELECT e.workflowId, e.targetId, MIN(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId"
            + " AND e.eventType IN :origins" + VISIBLE_NOW
            + " GROUP BY e.workflowId, e.targetId HAVING MIN(e.eventNo) < :position ORDER BY MIN(e.eventNo) DESC")
    List<Object[]> placedBefore(@Param("sessionId") String sessionId, @Param("origins") Collection<String> origins,
                                @Param("position") long position, @Param("viewer") String viewer, Pageable page);

    /** Session 마다 지금 {@code viewer} 에게 보이는 첫 말 — {@code [session id, workflow id, 말의 스트림 id]}. */
    @Query("SELECT f.sessionId, f.workflowId, f.targetId FROM QuringEvent f WHERE f.sessionId IN :ids"
            + " AND f.eventType = 'message.completed' AND f.eventNo = (SELECT MIN(e.eventNo) FROM QuringEvent e"
            + " WHERE e.sessionId = f.sessionId AND e.eventType = 'message.completed'" + VISIBLE_NOW + ")")
    List<Object[]> firstMessages(@Param("ids") Collection<String> sessionIds, @Param("viewer") String viewer);

    /** 한 Workflow 의 말·Node 가운데 지금 {@code viewer} 에게 보이는 것, 처음 사건 순서대로 — 모양은 {@link #placedBefore} 와 같다. */
    @Query("SELECT e.workflowId, e.targetId, MIN(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId"
            + " AND e.workflowId = :workflowId AND e.eventType IN :origins" + VISIBLE_NOW
            + " GROUP BY e.workflowId, e.targetId ORDER BY MIN(e.eventNo)")
    List<Object[]> placedIn(@Param("sessionId") String sessionId, @Param("workflowId") String workflowId,
                            @Param("origins") Collection<String> origins, @Param("viewer") String viewer);

    /** {@link #placedIn} 가운데 {@code targets} 만. */
    @Query("SELECT e.workflowId, e.targetId, MIN(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId"
            + " AND e.workflowId = :workflowId AND e.targetId IN :targets AND e.eventType IN :origins" + VISIBLE_NOW
            + " GROUP BY e.workflowId, e.targetId ORDER BY MIN(e.eventNo)")
    List<Object[]> placedAt(@Param("sessionId") String sessionId, @Param("workflowId") String workflowId,
                            @Param("targets") Collection<String> targets, @Param("origins") Collection<String> origins,
                            @Param("viewer") String viewer);

    /** 그 Workflow 들의 말·Node 가운데 지금 {@code viewer} 에게 보이는 것, 처음 사건 순서대로 — 모양은 {@link #placedBefore} 와 같다. */
    @Query("SELECT e.workflowId, e.targetId, MIN(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId"
            + " AND e.workflowId IN :workflowIds AND e.eventType IN :origins" + VISIBLE_NOW
            + " GROUP BY e.workflowId, e.targetId ORDER BY MIN(e.eventNo)")
    List<Object[]> placedInAny(@Param("sessionId") String sessionId, @Param("workflowIds") Collection<String> workflowIds,
                               @Param("origins") Collection<String> origins, @Param("viewer") String viewer);

    /** 그 키들의 처음 사건 번호 — 지금 {@code viewer} 에게 보이는 것만. */
    @Query("SELECT MIN(e.eventNo) FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.targetId IN :targets"
            + " AND e.eventType IN :origins" + VISIBLE_NOW + " GROUP BY e.workflowId, e.targetId")
    List<Long> positionsOf(@Param("sessionId") String sessionId, @Param("targets") Collection<String> targets,
                           @Param("origins") Collection<String> origins, @Param("viewer") String viewer);

    /** 한 Workflow 에서 대화에 공유한 말·Node 의 수. */
    @Query("SELECT COUNT(e) FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.workflowId = :workflowId"
            + " AND e.eventType IN ('message.shared', 'node.shared')")
    long countSharesOf(@Param("sessionId") String sessionId, @Param("workflowId") String workflowId);

    /** 그 키들을 가리키는 사건 전부. */
    @Query("SELECT e FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.targetId IN :targets ORDER BY e.eventNo")
    List<QuringEvent> findOf(@Param("sessionId") String sessionId, @Param("targets") Collection<String> targets);

    /** 그 Workflow 들에서 그 키들을 가리키는 사건 — 대화의 길이만큼 훑지 않는다. */
    @Query("SELECT e FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.workflowId IN :workflowIds"
            + " AND e.targetId IN :targets ORDER BY e.eventNo")
    List<QuringEvent> findOfIn(@Param("sessionId") String sessionId, @Param("workflowIds") Collection<String> workflowIds,
                               @Param("targets") Collection<String> targets);

    /** 한 Workflow 의 사건 전부. */
    @Query("SELECT e FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.workflowId = :workflowId"
            + " ORDER BY e.eventNo")
    List<QuringEvent> findOfWorkflow(@Param("sessionId") String sessionId, @Param("workflowId") String workflowId);

    /** 아직 요청자만 보는 말의 처음 사건 수 — 공유한 답은 Session 전체에 보이므로 세지 않는다. */
    @Query("SELECT COUNT(e) FROM QuringEvent e WHERE e.sessionId = :sessionId AND e.visibility <> 'session'"
            + " AND e.eventType IN ('message.started', 'message.completed') AND NOT EXISTS (SELECT 1 FROM QuringEvent x"
            + " WHERE x.sessionId = e.sessionId AND x.workflowId = e.workflowId AND x.targetId = e.targetId"
            + " AND x.eventType = 'message.shared')")
    long countRequesterMessages(@Param("sessionId") String sessionId);

    /**
     * Session 마다 {@code person} 이 아닌 사람이 끝난 답을 대화에 공유한 가장 나중 때 — 요청자 자신에게는 새 내용이 아니라 세지
     * 않는다.
     */
    @Query("SELECT e.sessionId, MAX(e.createdAt) FROM QuringEvent e WHERE e.sessionId IN :ids"
            + " AND e.eventType = 'message.shared' AND EXISTS (SELECT 1 FROM QuringWorkflow w"
            + " WHERE w.workflowId = e.workflowId AND w.userId <> :person) GROUP BY e.sessionId")
    List<Object[]> sharedAnswerAt(@Param("ids") Collection<String> sessionIds, @Param("person") String person);

    /** 그 Session 에서 말이 서거나 공유된 가장 나중 때. 없으면 null. */
    @Query("SELECT MAX(e.createdAt) FROM QuringEvent e WHERE e.sessionId = :id"
            + " AND e.eventType IN ('message.completed', 'message.shared')")
    LocalDateTime lastWordAt(@Param("id") String sessionId);

    // 그 사람이 참가한 여러 사람의 AI 대화에서 읽음 표시 뒤에 다른 사람의 턴에 선 사건.
    String OTHERS_UNREAD = " WHERE m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL"
            + " AND s.sessionId = m.sessionId AND s.deletedAt IS NULL AND s.unlistedFor IS NULL AND s.roomKind IS NULL"
            + " AND EXISTS (SELECT 1 FROM QuringSessionMember o WHERE o.sessionId = s.sessionId AND o.kind = 'person'"
            + " AND o.memberId <> :person)"
            + " AND e.sessionId = s.sessionId AND (m.readAt IS NULL OR e.createdAt > m.readAt)"
            + " AND w.workflowId = e.workflowId AND w.userId <> :person AND w.retractedAt IS NULL";

    /**
     * 그 사람이 참가한 여러 사람의 AI 대화마다 읽음 표시 뒤에 다른 사람이 한 말이나 공유한 답의 가장 나중 때 — {@code [session id, 때]}.
     * 트리거나 앱이 연 턴의 말은 들지 않는다 — 그 턴에 사람이 보탠 말은 {@link #joinedToCheck} 가 찾는다.
     */
    @Query("SELECT e.sessionId, MAX(e.createdAt) FROM QuringSessionMember m, QuringSession s, QuringEvent e,"
            + " QuringWorkflow w" + OTHERS_UNREAD
            + " AND (e.eventType = 'message.shared' OR e.eventType = 'message.completed'"
            + " AND w.workflowType IN ('POSTED', 'AGENT') AND w.triggerId IS NULL AND w.startedBy IS NULL"
            + " AND (e.visibility IS NULL OR e.visibility = 'session'))"
            + " GROUP BY e.sessionId")
    List<Object[]> wordsToCheck(@Param("person") String person);

    /**
     * {@link #wordsToCheck} 가 뺀 턴(트리거·기본 채팅·재시작이 연 것)의 말 가운데 저장된 글이 {@code pattern} 에 맞거나 여러 조각이라
     * 조각만으로는 모르는 것 — {@code [session id, 때, workflow id, 말의 스트림 id]}. 사람이 보탠 말인지는 글을 읽어 가린다.
     */
    @Query("SELECT DISTINCT e.sessionId, e.createdAt, e.workflowId, e.targetId FROM QuringSessionMember m,"
            + " QuringSession s, QuringEvent e, QuringWorkflow w, QuringTextStore p" + OTHERS_UNREAD
            + " AND e.eventType = 'message.completed' AND w.workflowType = 'AGENT'"
            + " AND (w.triggerId IS NOT NULL OR w.startedBy IS NOT NULL)"
            + " AND (e.visibility IS NULL OR e.visibility = 'session')"
            + " AND p.entityType = 'workflow' AND p.entityId = e.workflowId AND p.fieldName = e.targetId"
            + " AND (p.content LIKE :pattern OR p.seq = 1)")
    List<Object[]> joinedToCheck(@Param("person") String person, @Param("pattern") String pattern);

    /**
     * 그 사람이 지금 참가한 방마다 읽음 표시 뒤에 다른 사람이 공유한 에이전트 답의 가장 나중 때 — {@code [session id, 때]}. 들어오기 전에
     * 공유한 것은 세지 않는다. 방에서 한 말은 {@link QuringWorkflowRepository#roomWordsToCheck} 가 낸다.
     */
    @Query("SELECT e.sessionId, MAX(e.createdAt) FROM QuringSessionMember m, QuringSession s, QuringEvent e,"
            + " QuringWorkflow w WHERE m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL"
            + " AND s.sessionId = m.sessionId AND s.deletedAt IS NULL AND s.roomKind IS NOT NULL"
            + " AND e.sessionId = s.sessionId AND e.createdAt > COALESCE(m.readAt, m.joinedAt)"
            + " AND w.workflowId = e.workflowId AND w.userId <> :person AND w.retractedAt IS NULL"
            + " AND e.eventType = 'message.shared' GROUP BY e.sessionId")
    List<Object[]> roomAnswersToCheck(@Param("person") String person);

    /** 그 Workflow 의 첫 사건 앞에서 {@code viewer} 에게 보인 사건의 수 — 아직 사건이 없는 Workflow 면 지금까지 모두다. */
    @Query("SELECT COUNT(e) FROM QuringEvent e WHERE e.sessionId = :sessionId AND NOT EXISTS (SELECT 1 FROM"
            + " QuringEvent f WHERE f.workflowId = :workflowId AND f.eventNo <= e.eventNo)" + VISIBLE)
    long countVisibleBefore(@Param("sessionId") String sessionId, @Param("workflowId") String workflowId,
                            @Param("viewer") String viewer);
}
