package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuringNodeRepository extends Repository<QuringNode, String> {

    // DbSessionStore.handed 와 같은 규칙이다.
    String HANDED = " AND w.sessionId = s.sessionId AND s.deletedAt IS NULL AND s.unlistedFor IS NULL"
            + " AND s.roomKind IS NULL AND s.sessionId <> :defaultChat AND w.workflowType = 'AGENT'"
            + " AND w.userId = :person";

    // 도는 턴이 사람을 기다리는 질문·확인. 턴이 기다리지 않은 질문은 LATER 다. 끝나지 않은 질문의 상태는 이 둘뿐이고, 적지 않으면 색인이
    // 이름까지만 좁혀 화면이 카드를 물을 때마다 지금까지의 모든 질문을 읽는다.
    String WAITS = "w.workflowStatus = 'running' AND (n.nodeName = 'question' AND n.nodeStatus IN ('started', 'open')"
            + " AND n.nodeEnd IS NULL"
            + " OR n.nodeName = 'confirmation' AND n.nodeStatus = 'waiting')";
    String LATER = "n.nodeName = 'question' AND n.nodeStatus = 'open'";

    QuringNode save(QuringNode node);

    Optional<QuringNode> findById(String nodeId);

    @Query("SELECT n FROM QuringNode n WHERE n.nodeId IN :ids")
    List<QuringNode> findAllIn(@Param("ids") Collection<String> nodeIds);

    @Query("SELECT n FROM QuringNode n WHERE n.workflowId = :workflowId ORDER BY n.nodeSeq")
    List<QuringNode> findByWorkflow(@Param("workflowId") String workflowId);

    /** 그 턴의 계획과 지금 돌고 있는 도구 호출의 키 — 끝난 호출은 결과가 크고 몇이든 될 수 있어 들지 않는다. */
    @Query("SELECT n.nodeId FROM QuringNode n WHERE n.workflowId = :workflowId"
            + " AND (n.nodeName = 'plan' OR n.nodeName = 'toolCall' AND n.nodeStatus = 'running') ORDER BY n.nodeSeq")
    List<String> plansAndRunningCalls(@Param("workflowId") String workflowId);

    /** {@code workflowIds} 가운데 할 말 없이 끝난 턴. */
    @Query("SELECT n.workflowId FROM QuringNode n WHERE n.workflowId IN :ids AND n.nodeName = '"
            + DbWorkflowLog.QUIET_NODE + "'")
    List<String> quietAmong(@Param("ids") Collection<String> workflowIds);

    @Query("SELECT COALESCE(MAX(n.nodeSeq), 0) FROM QuringNode n WHERE n.workflowId = :workflowId")
    int maxSeq(@Param("workflowId") String workflowId);

    /** Session 의 Node 를 Workflow 순서, Node 순서대로. */
    @Query("SELECT n FROM QuringNode n, QuringWorkflow w WHERE n.workflowId = w.workflowId AND w.sessionId = :sessionId"
            + " AND n.nodeName IN :names ORDER BY w.workflowSeq, n.nodeSeq")
    List<QuringNode> findOfSession(@Param("sessionId") String sessionId, @Param("names") Collection<String> names);

    /** {@link #findOfSession} 에서 {@code viewer} 에게 보이는 Node 만 — requester 인 Node 는 Workflow 를 일으킨 사람의 것이다. */
    @Query("SELECT n FROM QuringNode n, QuringWorkflow w WHERE n.workflowId = w.workflowId AND w.sessionId = :sessionId"
            + " AND n.nodeName IN :names AND (n.visibility IS NULL OR n.visibility = 'session' OR w.userId = :viewer)"
            + " ORDER BY w.workflowSeq, n.nodeSeq")
    List<QuringNode> findVisibleOfSession(@Param("sessionId") String sessionId,
                                            @Param("names") Collection<String> names, @Param("viewer") String viewer);

    /**
     * 다른 대화의 도는 턴이 그 사람을 기다리는 카드와, 다른 대화의 턴이 기다리지 않고 물어 아직 답하지 않은 질문(턴이 끝났어도 든다. 기본
     * 채팅이 끝낸 대화의 것은 아니다) — 누가 시작한 턴이든 든다. 사람의 방과 {@code defaultChat} 자신의 카드는 들지 않는다. 먼저 선 것부터.
     *
     * @return {@code [QuringNode, QuringWorkflow, QuringSession]}
     */
    @Query("SELECT n, w, s FROM QuringNode n, QuringWorkflow w, QuringSession s WHERE n.workflowId = w.workflowId"
            + HANDED + " AND (" + WAITS + " OR " + LATER + " AND s.finishedAt IS NULL) ORDER BY n.nodeStart, n.nodeId")
    List<Object[]> findWaitingHanded(@Param("person") String person, @Param("defaultChat") String defaultChat);

    /**
     * 그 대화의 턴이 그 사람을 기다리는 카드와, 기다리지 않고 물어 아직 답하지 않은 질문.
     *
     * @return {@code [QuringNode, QuringWorkflow, QuringSession]}
     */
    @Query("SELECT n, w, s FROM QuringNode n, QuringWorkflow w, QuringSession s WHERE n.workflowId = w.workflowId"
            + " AND w.sessionId = s.sessionId AND s.deletedAt IS NULL AND s.sessionId = :sessionId"
            + " AND w.workflowType = 'AGENT' AND w.userId = :person AND (" + WAITS + " OR " + LATER + ")")
    List<Object[]> findWaitingOwn(@Param("person") String person, @Param("sessionId") String sessionId);

    /** {@link #findWaitingHanded} 의 턴이 냈고 사람이 답해 끝난 카드 — 나중에 끝난 것부터. 만료는 답이 아니다. */
    @Query("SELECT n, w, s FROM QuringNode n, QuringWorkflow w, QuringSession s WHERE n.workflowId = w.workflowId"
            + HANDED + " AND n.nodeEnd IS NOT NULL AND (n.nodeName = 'question' AND n.nodeStatus <> 'open'"
            + " OR n.nodeName = 'confirmation' AND n.nodeStatus IN ('approved', 'rejected', 'done'))"
            + " ORDER BY n.nodeEnd DESC, n.nodeId")
    List<Object[]> findAnsweredHanded(@Param("person") String person, @Param("defaultChat") String defaultChat,
                                      Pageable page);

    /** {@link #findWaitingHanded} 의 턴이 냈고 {@code after} 뒤에 끝난 카드 — 나중에 끝난 것부터. */
    @Query("SELECT n, w, s FROM QuringNode n, QuringWorkflow w, QuringSession s WHERE n.workflowId = w.workflowId"
            + HANDED + " AND n.nodeName IN ('question', 'confirmation') AND n.nodeEnd > :after AND n.nodeStatus <> 'open'"
            + " ORDER BY n.nodeEnd DESC, n.nodeId")
    List<Object[]> findEndedHanded(@Param("person") String person, @Param("defaultChat") String defaultChat,
                                   @Param("after") LocalDateTime after, Pageable page);

    /** 그 사람의 대화들이 함께 선 카드에 번호를 하나씩 정하게 한다. 기본 채팅이 없으면 카드는 저마다의 대화에만 선다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM QuringDefaultChat d WHERE d.userId = :person")
    Optional<QuringDefaultChat> lockDefaultChat(@Param("person") String person);

    /** 그 사람이 일으킨 턴의 카드 가운데 지금 서 있거나 {@code since} 뒤에 끝난 것의 키. */
    @Query("SELECT n.nodeId FROM QuringNode n, QuringWorkflow w WHERE n.workflowId = w.workflowId AND w.userId = :person"
            + " AND n.nodeName IN ('question', 'confirmation') AND (" + WAITS + " OR " + LATER + " OR n.nodeEnd > :since)")
    List<String> findNumbered(@Param("person") String person, @Param("since") LocalDateTime since);

    @Query("SELECT COUNT(n) FROM QuringNode n, QuringWorkflow w WHERE n.workflowId = w.workflowId"
            + " AND w.sessionId = :sessionId AND n.visibility <> 'session'")
    long countRequester(@Param("sessionId") String sessionId);

    /** 상태가 {@code from} 일 때만 바꾸고 그때를 끝난 때로 적는다 — 0 이면 다른 쪽이 먼저 바꿨다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringNode n SET n.nodeStatus = :to, n.nodeEnd = :at WHERE n.nodeId = :id AND n.nodeStatus = :from")
    int moveStatus(@Param("id") String nodeId, @Param("from") String from, @Param("to") String to,
                   @Param("at") LocalDateTime at);

    /** Session 의 질문 가운데 스트림 id 가 {@code sourceId} 인 것 — 오케스트레이터가 다시 뜨면 같은 id 를 또 쓸 수 있다. */
    @Query("SELECT n FROM QuringNode n, QuringWorkflow w WHERE n.workflowId = w.workflowId"
            + " AND w.sessionId = :sessionId AND n.nodeName = 'question' AND n.sourceId = :sourceId")
    List<QuringNode> findQuestions(@Param("sessionId") String sessionId, @Param("sourceId") String sourceId);

    /** Session 안에서 스트림 id 가 {@code sourceId} 인 Node 의 키. */
    @Query("SELECT n.nodeId FROM QuringNode n, QuringWorkflow w WHERE n.workflowId = w.workflowId"
            + " AND w.sessionId = :sessionId AND n.sourceId = :sourceId")
    List<String> idsBySource(@Param("sessionId") String sessionId, @Param("sourceId") String sourceId);
}
