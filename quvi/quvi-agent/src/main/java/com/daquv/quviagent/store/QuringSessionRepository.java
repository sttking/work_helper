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

interface QuringSessionRepository extends Repository<QuringSession, String> {

    QuringSession save(QuringSession session);

    Optional<QuringSession> findById(String sessionId);

    List<QuringSession> findAllById(Iterable<String> sessionIds);

    /** 지워지지 않은, 사람의 목록에 서는 대화가 열린 Universe. */
    @Query("SELECT DISTINCT s.universeId FROM QuringSession s WHERE s.universeId IS NOT NULL AND s.deletedAt IS NULL"
            + " AND s.unlistedFor IS NULL")
    List<Long> universesInUse();

    // 제목이 빈 줄에만 쓴다 — 첫 말이 두 인스턴스에서 겹쳐도, 사람이 먼저 바꿨어도 한 번만 이긴다.
    @Modifying
    @Query("UPDATE QuringSession s SET s.title = :title WHERE s.sessionId = :id AND s.title IS NULL"
            + " AND s.roomKind IS NULL")
    int fillTitle(@Param("id") String sessionId, @Param("title") String title);

    // 임시 제목이 그대로일 때만 자동 생성된 제목으로 갈아 끼운다 — 사람이 먼저 바꿨으면 덮지 않는다.
    @Modifying
    @Query("UPDATE QuringSession s SET s.title = :title WHERE s.sessionId = :id"
            + " AND s.roomKind IS NULL AND (s.title IS NULL OR s.title = :expected)")
    int replaceTitleIf(@Param("id") String sessionId, @Param("expected") String expected, @Param("title") String title);

    @Modifying
    @Query("UPDATE QuringSession s SET s.title = :title WHERE s.title = :earlier"
            + " AND s.sessionId IN (SELECT d.sessionId FROM QuringDefaultChat d)")
    int retitleDefaultChats(@Param("earlier") String earlier, @Param("title") String title);

    // 줄 전체를 저장하지 않고 이 칸만 쓴다 — 다른 인스턴스가 같은 줄의 다른 칸을 쓰는 중이어도 덮지 않는다.
    @Modifying
    @Query("UPDATE QuringSession s SET s.credentialAccount = :account WHERE s.sessionId = :id")
    int setCredentialAccount(@Param("id") String sessionId, @Param("account") String account);

    @Query("SELECT s.credentialAccount, COUNT(s) FROM QuringSession s WHERE s.credentialAccount IS NOT NULL"
            + " AND s.deletedAt IS NULL GROUP BY s.credentialAccount")
    List<Object[]> countByCredentialAccount();

    @Query("SELECT s FROM QuringSession s WHERE s.credentialAccount = :account AND s.deletedAt IS NULL")
    List<QuringSession> onCredentialAccount(@Param("account") String account);

    // 고정이 아직 from 인 줄에만 쓴다 — 두 관리자가 겹쳐도, 그사이 한도가 고정을 푼 대화도 덮지 않는다.
    @Modifying
    @Query("UPDATE QuringSession s SET s.credentialAccount = :to WHERE s.sessionId = :id AND s.credentialAccount = :from")
    int moveCredentialAccount(@Param("id") String sessionId, @Param("from") String from, @Param("to") String to);

    // 계정을 지우면 그 계정에 고정된 대화의 고정을 푼다 — 대화는 다음 턴에 풀이 새로 준다.
    @Modifying
    @Query("UPDATE QuringSession s SET s.credentialAccount = NULL WHERE s.credentialAccount = :account")
    int clearCredentialAccount(@Param("account") String account);

    // 이 칸들만 쓴다 — 다른 인스턴스가 같은 줄의 다른 칸을 쓰는 중이어도 덮지 않는다.
    @Modifying
    @Query("UPDATE QuringSession s SET s.limitStoppedAt = :at, s.limitStoppedAccount = :account WHERE s.sessionId = :id")
    int setLimitStop(@Param("id") String sessionId, @Param("at") LocalDateTime at, @Param("account") String account);

    // 비우는 쪽이 이긴다 — 같은 멈춤을 두 번 이어 가지 않게 값이 있는 줄에만 쓰고 쓴 줄 수로 이긴 쪽을 가린다.
    @Modifying
    @Query("UPDATE QuringSession s SET s.limitStoppedAt = NULL, s.limitStoppedAccount = NULL WHERE s.sessionId = :id"
            + " AND s.limitStoppedAt IS NOT NULL")
    int clearLimitStop(@Param("id") String sessionId);

    @Query("SELECT s FROM QuringSession s WHERE s.limitStoppedAt IS NOT NULL AND s.deletedAt IS NULL")
    List<QuringSession> limitStopped();

    @Query("SELECT s FROM QuringSession s WHERE s.sessionId IN :ids AND s.parentSessionId IS NOT NULL")
    List<QuringSession> subSessionsIn(@Param("ids") Collection<String> sessionIds);

    /** 그 기본 채팅이 연 지워지지 않은 대화, 최근 것부터. */
    @Query("SELECT s FROM QuringSession s WHERE s.parentSessionId = :parent AND s.deletedAt IS NULL"
            + " ORDER BY s.updatedAt DESC, s.sessionId")
    List<QuringSession> subSessionsOf(@Param("parent") String parentSessionId, Pageable page);

    // 도는 턴이 없는 줄에만 쓴다 — 고르는 사이에 턴이 섰으면 그 대화는 끝난 것이 아니다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.finishedAt = :at WHERE s.sessionId = :id AND s.finishedAt IS NULL"
            + " AND s.deletedAt IS NULL AND NOT EXISTS (SELECT 1 FROM QuringWorkflow w WHERE w.sessionId = s.sessionId"
            + " AND w.workflowStatus = 'running')")
    int finish(@Param("id") String sessionId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.finishedAt = NULL WHERE s.sessionId = :id AND s.finishedAt IS NOT NULL")
    int unfinish(@Param("id") String sessionId);

    String OF_PERSON = "SELECT s FROM QuringSession s WHERE s.deletedAt IS NULL AND s.unlistedFor IS NULL"
            + " AND s.roomKind IS NULL"
            + " AND (EXISTS (SELECT 1 FROM QuringSessionMember m WHERE m.sessionId = s.sessionId"
            + " AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL)"
            + " OR (s.userId = :person AND NOT EXISTS (SELECT 1 FROM QuringSessionMember x"
            + " WHERE x.sessionId = s.sessionId)))"
            + " AND (s.updatedAt < :at OR (s.updatedAt = :at AND s.sessionId > :id))";
    // 기본 채팅이 끝낸 대화는 사람의 목록에 서지 않는다.
    String LISTED = " AND s.finishedAt IS NULL";
    String NEWEST_FIRST = " ORDER BY s.updatedAt DESC, s.sessionId";

    /**
     * 사람이 참가자인 AI 대화를 최근 것부터 — 사람의 방은 {@link #findRooms} 가 낸다. {@code (updatedAt, id)} 가 커서 뒤인 것만 — 처음이면 {@code at} 이 먼 미래다. 참가자
     * 줄이 하나도 없는 Session 은 만든 사람이 참가자다.
     */
    @Query(OF_PERSON + LISTED + NEWEST_FIRST)
    List<QuringSession> findOfPerson(@Param("person") String person, @Param("at") LocalDateTime at,
                                            @Param("id") String id, Pageable page);

    /** {@link #findOfPerson} 에 끝낸 대화까지 — 기본 채팅이 찾을 때. */
    @Query(OF_PERSON + NEWEST_FIRST)
    List<QuringSession> findOfPersonWithFinished(@Param("person") String person, @Param("at") LocalDateTime at,
                                                 @Param("id") String id, Pageable page);

    /**
     * {@link #findOfPerson} 중 제목이나 맡은 일에 {@code search} 가 든 것 — 대소문자를 가리지 않는 부분 일치.
     *
     * @param search {@link QuringTexts#escapeLike} 를 거친 글 — 날 검색어를 넣으면 {@code %}·{@code _} 가 아무 글자로 읽힌다
     */
    @Query(OF_PERSON + LISTED + " AND (LOWER(s.title) LIKE LOWER(CONCAT('%', :search, '%')) ESCAPE '!'"
            + " OR LOWER(s.task) LIKE LOWER(CONCAT('%', :search, '%')) ESCAPE '!')" + NEWEST_FIRST)
    List<QuringSession> findOfPersonTitled(@Param("person") String person, @Param("search") String search,
                                             @Param("at") LocalDateTime at, @Param("id") String id, Pageable page);

    /**
     * 사람이 참가자인 Session 가운데 그 사람이 고정했거나, 에이전트 Workflow 가 돌거나, 샌드박스에 띄워 둔 명령을 기다리거나, {@code working} 에
     * 든 것 — 최근 것부터.
     */
    @Query("SELECT s FROM QuringSession s WHERE s.deletedAt IS NULL AND s.unlistedFor IS NULL"
            + " AND s.roomKind IS NULL"
            + " AND (EXISTS (SELECT 1 FROM QuringSessionMember m WHERE m.sessionId = s.sessionId"
            + " AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL)"
            + " OR (s.userId = :person AND NOT EXISTS (SELECT 1 FROM QuringSessionMember x"
            + " WHERE x.sessionId = s.sessionId)))"
            + " AND (EXISTS (SELECT 1 FROM QuringSessionMember p WHERE p.sessionId = s.sessionId"
            + " AND p.memberId = :person AND p.pinnedAt IS NOT NULL)"
            + " OR EXISTS (SELECT 1 FROM QuringWorkflow w WHERE w.sessionId = s.sessionId"
            + " AND w.workflowType = 'AGENT' AND w.workflowStatus = 'running')"
            + " OR EXISTS (SELECT 1 FROM QuringSessionWait c WHERE c.sessionId = s.sessionId"
            + " AND c.sourceServer = '" + SessionWaitStore.SANDBOX + "' AND c.waitStatus = 'waiting')"
            + " OR s.sessionId IN :working)"
            + LISTED + NEWEST_FIRST)
    List<QuringSession> findStandingOf(@Param("person") String person, @Param("working") Collection<String> working);

    /** 사람이 참가자인 Session 가운데 사람의 답이나 쓰기 확인을 기다리는 Node 가 있는 것 — 사람의 방도 든다. 누구를 기다리는지는 가리지 않는다. */
    @Query("SELECT s FROM QuringSession s WHERE s.deletedAt IS NULL AND s.unlistedFor IS NULL"
            + " AND (EXISTS (SELECT 1 FROM QuringSessionMember m WHERE m.sessionId = s.sessionId"
            + " AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL)"
            + " OR (s.userId = :person AND NOT EXISTS (SELECT 1 FROM QuringSessionMember x"
            + " WHERE x.sessionId = s.sessionId)))"
            + " AND EXISTS (SELECT 1 FROM QuringWorkflow w, QuringNode n WHERE w.sessionId = s.sessionId"
            + " AND w.workflowType = 'AGENT' AND w.workflowStatus = 'running' AND n.workflowId = w.workflowId"
            + " AND n.nodeName IN ('question', 'confirmation'))")
    List<QuringSession> findAskingOf(@Param("person") String person);

    @Query("SELECT s FROM QuringSession s WHERE s.sessionId IN :ids")
    List<QuringSession> findAllIn(@Param("ids") Collection<String> sessionIds);

    // 1:1 을 목록에서 지운 사람에게는 그 뒤에 말이 온 방만 — 방의 일(NOTICE)은 방을 되돌리지 않는다.
    String IN_ROOM = " AND EXISTS (SELECT 1 FROM QuringSessionMember m WHERE m.sessionId = s.sessionId"
            + " AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL"
            + " AND (m.hiddenSeq IS NULL OR EXISTS (SELECT 1 FROM QuringWorkflow w WHERE w.sessionId = s.sessionId"
            + " AND w.workflowType <> 'NOTICE' AND w.workflowSeq > m.hiddenSeq)))";

    /** 사람이 참가자인 방을 최근에 말이 온 것부터 — 커서는 {@link #findOfPerson} 과 같다. */
    @Query("SELECT s FROM QuringSession s WHERE s.deletedAt IS NULL AND s.roomKind IS NOT NULL" + IN_ROOM
            + " AND (s.updatedAt < :at OR (s.updatedAt = :at AND s.sessionId > :id))" + NEWEST_FIRST)
    List<QuringSession> findRooms(@Param("person") String person, @Param("at") LocalDateTime at,
                                  @Param("id") String id, Pageable page);

    @Query("SELECT s FROM QuringSession s WHERE s.deletedAt IS NULL AND s.roomKind = 'notice'"
            + " ORDER BY s.sessionStart, s.sessionId")
    List<QuringSession> noticeRooms();

    // 이 칸만 쓴다 — 0 이면 이미 그 상태다. 두 사람이 함께 눌러도 방에 표시가 하나만 남는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.agentsClosedAt = :at WHERE s.sessionId = :id AND s.agentsClosedAt IS NULL")
    int closeToAgents(@Param("id") String sessionId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.agentsClosedAt = NULL WHERE s.sessionId = :id AND s.agentsClosedAt IS NOT NULL")
    int openToAgents(@Param("id") String sessionId);

    boolean existsBySessionIdAndAgentsClosedAtIsNotNull(String sessionId);

    @Query("SELECT s.openedByClient FROM QuringSession s WHERE s.sessionId = :id AND s.openedByClient IS NOT NULL")
    Optional<String> openedByClient(@Param("id") String sessionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.openedByClient = :client WHERE s.sessionId = :id")
    int setOpenedByClient(@Param("id") String sessionId, @Param("client") String client);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.orchestratorEpoch = COALESCE(s.orchestratorEpoch, 0) + 1 WHERE s.sessionId = :id")
    int raiseOrchestratorEpoch(@Param("id") String sessionId);

    @Query("SELECT s.orchestratorEpoch FROM QuringSession s WHERE s.sessionId = :id")
    Long orchestratorEpoch(@Param("id") String sessionId);

    @Query("SELECT COUNT(s) FROM QuringSession s WHERE s.sessionId = :id AND s.mergeBlockedAt IS NOT NULL")
    long countMergeBlocked(@Param("id") String sessionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.mergeBlockedAt = :at WHERE s.sessionId = :id AND s.mergeBlockedAt IS NULL")
    int blockMerge(@Param("id") String sessionId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.mergeBlockedAt = NULL WHERE s.sessionId = :id AND s.mergeBlockedAt IS NOT NULL")
    int unblockMerge(@Param("id") String sessionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSession s SET s.orchestratorAdapter = :adapter WHERE s.sessionId = :id"
            + " AND s.orchestratorAdapter = :none")
    int assignOrchestrator(@Param("id") String sessionId, @Param("adapter") String adapter,
                           @Param("none") String none);
}
