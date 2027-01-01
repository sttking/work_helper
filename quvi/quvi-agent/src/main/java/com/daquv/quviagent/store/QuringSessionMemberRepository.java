package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringSessionMemberRepository extends Repository<QuringSessionMember, QuringSessionMemberId> {

    QuringSessionMember save(QuringSessionMember member);

    @Query("SELECT m FROM QuringSessionMember m WHERE m.sessionId = :sessionId AND m.memberId = :memberId")
    Optional<QuringSessionMember> findOne(@Param("sessionId") String sessionId,
                                                 @Param("memberId") String memberId);

    /** 나간 참가자까지 — 들어온 순서대로. */
    @Query("SELECT m FROM QuringSessionMember m WHERE m.sessionId = :sessionId"
            + " ORDER BY m.joinedAt, m.kind DESC, m.memberId")
    List<QuringSessionMember> findAllOf(@Param("sessionId") String sessionId);

    // 앞으로 갈 때만 쓴다 — 두 기기가 뒤섞여 보내도 늦은 값이 이긴다. 0 이면 이미 그만큼 읽었거나 참가자가 아니다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.readAt = :at, m.markedAt = CURRENT_TIMESTAMP"
            + " WHERE m.sessionId = :sessionId AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL"
            + " AND (m.readAt IS NULL OR m.readAt < :at)")
    int advanceRead(@Param("sessionId") String sessionId, @Param("person") String person,
                    @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.pinnedAt = :at, m.markedAt = CURRENT_TIMESTAMP"
            + " WHERE m.sessionId = :sessionId AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL"
            + " AND m.pinnedAt IS NULL")
    int pin(@Param("sessionId") String sessionId, @Param("person") String person, @Param("at") LocalDateTime at);

    /** 나간 사람의 고정도 지운다 — 다시 들어와도 고정된 채로 돌아오지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.pinnedAt = NULL, m.markedAt = CURRENT_TIMESTAMP"
            + " WHERE m.sessionId = :sessionId AND m.memberId = :person AND m.kind = 'person'"
            + " AND m.pinnedAt IS NOT NULL")
    int unpin(@Param("sessionId") String sessionId, @Param("person") String person);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.groupId = :groupId, m.markedAt = CURRENT_TIMESTAMP"
            + " WHERE m.sessionId = :sessionId AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL")
    int setGroup(@Param("sessionId") String sessionId, @Param("person") String person,
                 @Param("groupId") String groupId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.groupId = NULL, m.markedAt = CURRENT_TIMESTAMP"
            + " WHERE m.memberId = :person AND m.groupId = :groupId AND m.kind = 'person'")
    int clearGroup(@Param("person") String person, @Param("groupId") String groupId);

    /** 그 Session 의 지금 사람 참가자 줄과 {@code also}(막 나간 사람)의 줄에 바뀜을 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.markedAt = CURRENT_TIMESTAMP WHERE m.sessionId IN :sessionIds"
            + " AND m.kind = 'person' AND (m.leftAt IS NULL OR m.memberId = :also)")
    int mark(@Param("sessionIds") Collection<String> sessionIds, @Param("also") String also);

    @Query("SELECT m FROM QuringSessionMember m WHERE m.sessionId IN :sessionIds AND m.kind = 'person'"
            + " AND (m.leftAt IS NULL OR m.memberId = :also)")
    List<QuringSessionMember> markedOf(@Param("sessionIds") Collection<String> sessionIds,
                                         @Param("also") String also);

    @Query("SELECT m FROM QuringSessionMember m WHERE m.memberId = :person AND m.sessionId IN :sessionIds")
    List<QuringSessionMember> rowsOf(@Param("person") String person,
                                       @Param("sessionIds") Collection<String> sessionIds);

    /** 그 사람들의 줄 가운데 {@code since} 뒤에 바뀜이 적힌 것 — 나간 줄도 든다(나간 것도 목록의 바뀜이다). */
    @Query("SELECT m FROM QuringSessionMember m WHERE m.memberId IN :people AND m.kind = 'person'"
            + " AND m.markedAt > :since")
    List<QuringSessionMember> markedSince(@Param("people") Collection<String> people,
                                            @Param("since") LocalDateTime since);

    @Query("SELECT MAX(m.markedAt) FROM QuringSessionMember m WHERE m.memberId IN :people AND m.kind = 'person'")
    LocalDateTime lastMark(@Param("people") Collection<String> people);

    /** 사람마다 지금 참가자인 Session 의 수 — 지워져 줄째 사라진 Session 을 다른 인스턴스가 알아채는 길이다. */
    @Query("SELECT m.memberId, COUNT(m) FROM QuringSessionMember m WHERE m.memberId IN :people"
            + " AND m.kind = 'person' AND m.leftAt IS NULL GROUP BY m.memberId")
    List<Object[]> activeCounts(@Param("people") Collection<String> people);

    @Query("SELECT m.memberId, m.sessionId FROM QuringSessionMember m WHERE m.memberId IN :people"
            + " AND m.kind = 'person' AND m.leftAt IS NULL")
    List<Object[]> activeSessions(@Param("people") Collection<String> people);

    // 앞으로 갈 때만 쓴다 — 0 이면 이미 그만큼 읽었거나 참가자가 아니다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.readSeq = :seq, m.markedAt = CURRENT_TIMESTAMP"
            + " WHERE m.sessionId = :sessionId AND m.memberId = :person AND m.kind = 'person' AND m.leftAt IS NULL"
            + " AND (m.readSeq IS NULL OR m.readSeq < :seq)")
    int advanceReadSeq(@Param("sessionId") String sessionId, @Param("person") String person, @Param("seq") int seq);

    /** @param seq 이 말까지를 목록에서 지운다. null 이면 다시 보인다 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.hiddenSeq = :seq, m.markedAt = CURRENT_TIMESTAMP"
            + " WHERE m.sessionId = :sessionId AND m.memberId = :person AND m.kind = 'person'")
    int hide(@Param("sessionId") String sessionId, @Param("person") String person, @Param("seq") Integer seq);

    /** 다시 들어온 사람의 읽은 자리를 지운다 — 떠나 있던 동안의 말은 안 읽음이 아니다({@code joinedSeq}). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringSessionMember m SET m.readSeq = NULL, m.hiddenSeq = NULL"
            + " WHERE m.sessionId = :sessionId AND m.memberId = :person")
    int resetRead(@Param("sessionId") String sessionId, @Param("person") String person);

    @Query("SELECT m FROM QuringSessionMember m WHERE m.sessionId IN :sessionIds AND m.leftAt IS NULL"
            + " ORDER BY m.sessionId, m.joinedAt, m.kind DESC, m.memberId")
    List<QuringSessionMember> activeOf(@Param("sessionIds") Collection<String> sessionIds);

    @Query("SELECT COUNT(m) FROM QuringSessionMember m WHERE m.sessionId = :sessionId AND m.kind = 'person'"
            + " AND m.leftAt IS NULL")
    long countPeople(@Param("sessionId") String sessionId);

    @Query("SELECT m FROM QuringSessionMember m WHERE m.sessionId = :sessionId AND m.kind = 'person'"
            + " AND m.leftAt IS NULL AND m.writerAt IS NOT NULL ORDER BY m.joinedAt, m.memberId")
    List<QuringSessionMember> writersOf(@Param("sessionId") String sessionId);
}
