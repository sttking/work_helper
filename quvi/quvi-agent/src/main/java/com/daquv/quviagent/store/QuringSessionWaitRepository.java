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

interface QuringSessionWaitRepository extends Repository<QuringSessionWait, String> {

    QuringSessionWait save(QuringSessionWait wait);

    Optional<QuringSessionWait> findById(String waitId);

    @Query("SELECT w FROM QuringSessionWait w WHERE w.waitStatus = 'waiting' AND w.nextReadAt <= :now"
            + " ORDER BY w.nextReadAt, w.waitId")
    List<QuringSessionWait> due(@Param("now") LocalDateTime now, Pageable page);

    /** 읽을 차례를 가져간다 — 여러 인스턴스 가운데 이 문장이 1 을 받은 쪽만 읽는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.nextReadAt = :next WHERE w.waitId = :id AND w.waitStatus = 'waiting'"
            + " AND w.nextReadAt = :seen")
    int claim(@Param("id") String waitId, @Param("seen") LocalDateTime seen, @Param("next") LocalDateTime next);

    /** 다음 차례를 당긴다 — {@code except} 는 그대로 둔다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.nextReadAt = :now WHERE w.sessionId = :session AND w.sourceServer = :server"
            + " AND w.waitStatus = 'waiting' AND w.nextReadAt > :now AND w.waitId <> :except")
    int readNow(@Param("session") String sessionId, @Param("server") String server, @Param("except") String except,
                @Param("now") LocalDateTime now);

    /** 같은 것을 기다리는 줄의 다음 차례를 당긴다 — 어느 대화의 것이든. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.nextReadAt = :now WHERE w.sourceServer = :server AND w.callTool = :tool"
            + " AND w.waitStatus = 'waiting' AND w.nextReadAt > :now")
    int readAllNow(@Param("server") String server, @Param("tool") String tool, @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.nextReadAt = :at WHERE w.waitId = :id AND w.waitStatus = 'waiting'")
    int readAt(@Param("id") String waitId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.lastReadValue = :value, w.failingSince = NULL, w.readError = NULL"
            + " WHERE w.waitId = :id AND w.waitStatus = 'waiting'")
    int seen(@Param("id") String waitId, @Param("value") String value);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.failingSince = COALESCE(w.failingSince, :now), w.readError = :error"
            + " WHERE w.waitId = :id AND w.waitStatus = 'waiting'")
    int unread(@Param("id") String waitId, @Param("error") String error, @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'ready', w.outcome = :outcome, w.readyAt = :now"
            + " WHERE w.waitId = :id AND w.waitStatus = 'waiting'")
    int ready(@Param("id") String waitId, @Param("outcome") String outcome, @Param("now") LocalDateTime now);

    @Query("SELECT DISTINCT w.sessionId FROM QuringSessionWait w WHERE w.waitStatus = 'ready'")
    List<String> sessionsToTell();

    @Query("SELECT w FROM QuringSessionWait w WHERE w.sessionId = :session AND w.waitStatus = 'ready'"
            + " ORDER BY w.readyAt, w.waitId")
    List<QuringSessionWait> toTell(@Param("session") String sessionId);

    /** 아직 전하지 않은 것 — 기다리는 것과 전할 것이 있는 것, 먼저 등록한 것부터. */
    @Query("SELECT w FROM QuringSessionWait w WHERE w.sessionId = :session AND w.userId = :user"
            + " AND w.waitStatus IN ('waiting', 'ready') ORDER BY w.createdAt, w.waitId")
    List<QuringSessionWait> open(@Param("session") String sessionId, @Param("user") String userId);

    @Query("SELECT w FROM QuringSessionWait w WHERE w.sessionId IN :sessions AND w.userId = :user"
            + " AND w.waitStatus IN ('waiting', 'ready') ORDER BY w.createdAt, w.waitId")
    List<QuringSessionWait> openIn(@Param("sessions") Collection<String> sessionIds, @Param("user") String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'told', w.outcome = 'met', w.toldAt = :now"
            + " WHERE w.sessionId = :session AND w.userId = :user AND w.sourceServer = :server"
            + " AND w.waitStatus IN ('waiting', 'ready')")
    int heard(@Param("session") String sessionId, @Param("user") String userId, @Param("server") String server,
              @Param("now") LocalDateTime now);

    @Query("SELECT COUNT(w) FROM QuringSessionWait w WHERE w.sessionId = :session"
            + " AND w.waitStatus IN ('waiting', 'ready')")
    long countOpen(@Param("session") String sessionId);

    @Query("SELECT DISTINCT w.sessionId FROM QuringSessionWait w WHERE w.sessionId IN :sessions"
            + " AND w.sourceServer = :server AND w.waitStatus = 'waiting'")
    List<String> waitingOn(@Param("server") String server, @Param("sessions") Collection<String> sessionIds);

    @Query("SELECT w FROM QuringSessionWait w WHERE w.sessionId = :session AND w.sourceServer = :server"
            + " AND w.waitStatus = 'waiting' ORDER BY w.createdAt, w.waitId")
    List<QuringSessionWait> waiting(@Param("session") String sessionId, @Param("server") String server);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'dropped' WHERE w.waitId = :id AND w.waitStatus = 'waiting'")
    int dropOne(@Param("id") String waitId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'told', w.toldAt = :now, w.toldWorkflowId = :workflowId"
            + " WHERE w.waitId IN :ids AND w.waitStatus = 'ready'")
    int told(@Param("ids") Collection<String> waitIds, @Param("workflowId") String workflowId,
             @Param("now") LocalDateTime now);

    /** 그 대화의 전하지 않은 것을 모두 거둔다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'dropped' WHERE w.sessionId = :session AND w.userId = :user"
            + " AND w.waitStatus IN ('waiting', 'ready')")
    int drop(@Param("session") String sessionId, @Param("user") String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'cancelled' WHERE w.waitId = :id AND w.sessionId = :session"
            + " AND w.userId = :user AND w.waitStatus IN ('waiting', 'ready')")
    int cancel(@Param("id") String waitId, @Param("session") String sessionId, @Param("user") String userId);

    /** 거두되 그 명령은 아직 끝내지 못했다 — failingSince 가 거둔 때다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'ending', w.nextReadAt = :now, w.failingSince = :now"
            + " WHERE w.waitId = :id AND w.sessionId = :session AND w.userId = :user AND w.sourceServer = :server"
            + " AND w.waitStatus = 'waiting'")
    int cancelCommand(@Param("id") String waitId, @Param("session") String sessionId, @Param("user") String userId,
                      @Param("server") String server, @Param("now") LocalDateTime now);

    @Query("SELECT w FROM QuringSessionWait w WHERE w.waitStatus = 'ending' AND w.nextReadAt <= :now"
            + " ORDER BY w.nextReadAt, w.waitId")
    List<QuringSessionWait> toEnd(@Param("now") LocalDateTime now, Pageable page);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.nextReadAt = :next WHERE w.waitId = :id AND w.waitStatus = 'ending'"
            + " AND w.nextReadAt = :seen")
    int claimEnding(@Param("id") String waitId, @Param("seen") LocalDateTime seen, @Param("next") LocalDateTime next);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionWait w SET w.waitStatus = 'cancelled' WHERE w.waitId = :id AND w.waitStatus = 'ending'")
    int commandEnded(@Param("id") String waitId);
}
