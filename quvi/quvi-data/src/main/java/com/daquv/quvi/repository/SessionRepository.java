package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.service.workflow.SessionService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Conversation Session Repository.
 *
 * <p>chat(session) 진입자가 sessionId 기준으로 조회. `/nl2sql` direct caller 는 사용 안 함
 * (의도된 비대칭).</p>
 */
@Repository
public interface SessionRepository extends JpaRepository<Session, String> {

    Optional<Session> findBySessionId(String sessionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Session s SET s.effortPreset = :preset WHERE s.sessionId = :sessionId")
    int updateEffortPreset(@Param("sessionId") String sessionId, @Param("preset") String preset);

    List<Session> findByUserIdOrderBySessionStartDesc(String userId);

    /**
     * {@code cutoff} 뒤로 아무 일도 없는 session — 시작·끝이 모두 앞이고 그 안의 turn 도 앞에서 시작해 앞에서 끝났다. 대화 말은
     * 이 문장이 보지 않는다(chat 이 꺼진 배포에는 그 표가 없다) — 호출자가 따로 가른다. 콘솔 agent·테스트 turn 이 남은 session 도
     * 고르지 않는다 — 그 turn 은 그 정리({@link BotWorkflowFilter})의 몫이라, 그 정리가 걷은 뒤에야 고른다. id 순이다.
     */
    @Query("SELECT s.sessionId FROM Session s WHERE s.sessionStart < :cutoff"
         + " AND (s.sessionEnd IS NULL OR s.sessionEnd < :cutoff)"
         + " AND NOT EXISTS (SELECT 1 FROM Workflow w WHERE w.sessionId = s.sessionId"
         + " AND (w.workflowStart >= :cutoff OR w.workflowEnd >= :cutoff))"
         + " AND NOT EXISTS (SELECT 1 FROM Workflow w WHERE w.sessionId = s.sessionId " + BotWorkflowFilter.W + ")"
         + " ORDER BY s.sessionId")
    List<String> findIdleSessionIds(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    @Modifying
    @Query("DELETE FROM Session s WHERE s.sessionId = :sessionId")
    int deleteBySessionId(@Param("sessionId") String sessionId);

    /** channel 표지(MCP 로 연 session 등)가 있는 session 과 Eval 가 연 session 은 목록에서 뺀다. */
    // 읽은 뒤 Java 에서 거르면 표지 붙은 session 이 몰린 구간에서 쪽이 비고 다음 커서가 끊겨, 그보다 오래된 대화에 닿지 못한다.
    // Eval 의 session 은 표지가 아니라 예약 접두어로 거른다 — 표지 없이 이미 쌓인 지난 실행의 session 도 함께 빠진다.
    String LISTED_ONLY = "AND s.channel IS NULL " +
            "AND s.sessionId NOT LIKE '" + SessionService.EVAL_SESSION_PREFIX + "%' " +
            "AND s.sessionId NOT LIKE '" + SessionService.FORMER_EVAL_SESSION_PREFIX + "%' ";

    @Query("SELECT s.sessionId FROM Session s WHERE s.sessionId IN :sessionIds AND s.channel IS NOT NULL")
    List<String> findUnlistedIdsAmong(@Param("sessionIds") List<String> sessionIds);

    @Query("SELECT s.planTurn FROM Session s WHERE s.sessionId = :sessionId")
    Optional<String> findPlanTurn(@Param("sessionId") String sessionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Session s SET s.planTurn = :workflowId WHERE s.sessionId = :sessionId")
    int updatePlanTurn(@Param("sessionId") String sessionId, @Param("workflowId") String workflowId);

    @Query("SELECT s.sessionId, s.conversationTriggerId FROM Session s"
            + " WHERE s.sessionId IN :sessionIds AND s.conversationTriggerId IS NOT NULL")
    List<Object[]> findConversationTriggerIds(@Param("sessionIds") List<String> sessionIds);

    /** 이미 적힌 행은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Session s SET s.conversationTriggerId = :triggerId"
            + " WHERE s.sessionId = :sessionId AND s.conversationTriggerId IS NULL")
    int markConversationTrigger(@Param("sessionId") String sessionId, @Param("triggerId") String triggerId);

    /** 이미 적힌 행은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Session s SET s.planTurn = :workflowId WHERE s.sessionId = :sessionId AND s.planTurn IS NULL")
    int adoptPlanTurn(@Param("sessionId") String sessionId, @Param("workflowId") String workflowId);

    // 맡아 둔 Trigger turn 의 표시 — ConversationTriggerHeldTurns 만 부른다.

    @Query("SELECT COUNT(s) FROM Session s WHERE s.sessionId = :sessionId AND s.triggerTurnHeld = :held")
    long countTriggerTurnHeld(@Param("sessionId") String sessionId, @Param("held") Boolean held);

    /** 표시가 없을 때만 세운다 — 세웠으면 1. 대화 행이 없으면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Session s SET s.triggerTurnHeld = :held WHERE s.sessionId = :sessionId AND s.triggerTurnHeld IS NULL")
    int holdTriggerTurn(@Param("sessionId") String sessionId, @Param("held") Boolean held);

    /** 표시가 서 있을 때만 비운다 — 동시에 비운 쪽 중 하나만 1 을 받는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Session s SET s.triggerTurnHeld = NULL WHERE s.sessionId = :sessionId AND s.triggerTurnHeld = :held")
    int takeTriggerTurn(@Param("sessionId") String sessionId, @Param("held") Boolean held);

    /** 표지가 이미 있는 행은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Session s SET s.channel = :channel WHERE s.sessionId IN :sessionIds AND s.channel IS NULL")
    int markChannel(@Param("sessionIds") List<String> sessionIds, @Param("channel") String channel);

    /**
     * Cursor-based sidebar listing — {@code excluded}(사용자가 지운 deleted) 는 넷 모두에서 빠진다.
     * search 분기는 별도 메서드 — PostgreSQL 의 type-inference 가
     * untyped null 파라미터를 bytea 로 추정해 `lower(bytea) does not exist` 로 터지는 케이스를
     * 회피하기 위해 search=null 경로에선 LOWER/CONCAT 자체를 SQL 에 포함하지 않는다.
     */
    @Query("SELECT s FROM Session s WHERE s.userId = :userId " +
            "AND s.sessionStatus <> :excluded " +
            "AND s.sessionId NOT LIKE '" + Session.TRIGGER_SESSION_PREFIX + "%' " +
            LISTED_ONLY +
            "ORDER BY s.sessionStart DESC, s.sessionId DESC")
    List<Session> findByUserIdForSidebar(@Param("userId") String userId,
                                         @Param("excluded") SessionStatus excluded,
                                         Pageable pageable);

    // session_question 은 text_store(SESSION, "sessionQuestion") 로 이전됨 — 검색은 TextStore 를
    // EXISTS 서브쿼리로 조인한다. content 는 chunk(VARCHAR(4000)) 단위라 chunk 경계를 가로지르는
    // 검색어는 못 잡지만, session 첫 발화는 사실상 단일 chunk 라 무해.
    @Query("SELECT s FROM Session s WHERE s.userId = :userId " +
            "AND s.sessionStatus <> :excluded " +
            "AND EXISTS (SELECT 1 FROM TextStore ts WHERE ts.entityType = 'SESSION' " +
            "  AND ts.fieldName = 'sessionQuestion' AND ts.entityId = s.sessionId " +
            "  AND LOWER(ts.content) LIKE LOWER(CONCAT('%', :search, '%'))) " +
            LISTED_ONLY +
            "ORDER BY s.sessionStart DESC, s.sessionId DESC")
    List<Session> findByUserIdForSidebarWithSearch(@Param("userId") String userId,
                                                   @Param("excluded") SessionStatus excluded,
                                                   @Param("search") String search,
                                                   Pageable pageable);

    @Query("SELECT s FROM Session s WHERE s.userId = :userId " +
            "AND s.sessionStatus <> :excluded " +
            "AND s.sessionId NOT LIKE '" + Session.TRIGGER_SESSION_PREFIX + "%' " +
            "AND (s.sessionStart < :cursor OR (s.sessionStart = :cursor AND s.sessionId < :cursorId)) " +
            LISTED_ONLY +
            "ORDER BY s.sessionStart DESC, s.sessionId DESC")
    List<Session> findByUserIdForSidebarWithCursor(@Param("userId") String userId,
                                                   @Param("excluded") SessionStatus excluded,
                                                   @Param("cursor") LocalDateTime cursor,
                                                   @Param("cursorId") String cursorId,
                                                   Pageable pageable);

    @Query("SELECT s FROM Session s WHERE s.userId = :userId " +
            "AND s.sessionStatus <> :excluded " +
            "AND (s.sessionStart < :cursor OR (s.sessionStart = :cursor AND s.sessionId < :cursorId)) " +
            "AND EXISTS (SELECT 1 FROM TextStore ts WHERE ts.entityType = 'SESSION' " +
            "  AND ts.fieldName = 'sessionQuestion' AND ts.entityId = s.sessionId " +
            "  AND LOWER(ts.content) LIKE LOWER(CONCAT('%', :search, '%'))) " +
            LISTED_ONLY +
            "ORDER BY s.sessionStart DESC, s.sessionId DESC")
    List<Session> findByUserIdForSidebarWithCursorAndSearch(@Param("userId") String userId,
                                                            @Param("excluded") SessionStatus excluded,
                                                            @Param("cursor") LocalDateTime cursor,
                                                            @Param("cursorId") String cursorId,
                                                            @Param("search") String search,
                                                            Pageable pageable);

    /**
     * 해체 요약이 "지우지 않는 것" 으로 세어 보이는 수 — 대화 기록은 영구 보존이라 이 값은
     * 삭제 대상 개수가 아니라 <b>남는 개수</b>다.
     */
    long countByUniverseId(Long universeId);

    /**
     * Trigger 가 연 session 을 Trigger 별로 — [Trigger id, 대화 수, 가장 최근 시작]. Trigger id 는 session id 의 앞머리 뒤 UUID 36자다
     * ({@link Session#triggerSessionId}).
     */
    @Query("SELECT SUBSTRING(s.sessionId, " + Session.TRIGGER_ID_FROM + ", 36), COUNT(s), MAX(s.sessionStart) " +
            "FROM Session s WHERE s.userId = :userId AND s.sessionStatus <> :excluded " +
            "AND s.sessionId LIKE '" + Session.TRIGGER_SESSION_PREFIX + "%' " +
            "GROUP BY SUBSTRING(s.sessionId, " + Session.TRIGGER_ID_FROM + ", 36)")
    List<Object[]> countTriggerSessionsByTrigger(@Param("userId") String userId,
                                                 @Param("excluded") SessionStatus excluded);

    /** @param prefix 그 Trigger 의 session id 앞머리 + {@code %} */
    @Query("SELECT s FROM Session s WHERE s.userId = :userId AND s.sessionStatus <> :excluded " +
            "AND s.sessionId LIKE :prefix ORDER BY s.sessionStart DESC, s.sessionId DESC")
    List<Session> findTriggerSessions(@Param("userId") String userId, @Param("excluded") SessionStatus excluded,
                                      @Param("prefix") String prefix, Pageable pageable);

    @Query("SELECT s FROM Session s WHERE s.userId = :userId AND s.sessionStatus <> :excluded " +
            "AND s.sessionId LIKE :prefix " +
            "AND (s.sessionStart < :cursor OR (s.sessionStart = :cursor AND s.sessionId < :cursorId)) " +
            "ORDER BY s.sessionStart DESC, s.sessionId DESC")
    List<Session> findTriggerSessionsWithCursor(@Param("userId") String userId, @Param("excluded") SessionStatus excluded,
                                                @Param("prefix") String prefix, @Param("cursor") LocalDateTime cursor,
                                                @Param("cursorId") String cursorId, Pageable pageable);
}
