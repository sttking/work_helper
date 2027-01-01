package com.daquv.quvi.chat.repository;

import com.daquv.quvi.chat.entity.ChatMessage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Repository
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    /**
     * 최신 turn 이 page 0 이다 — 대화 화면이 아래에서 위로 거슬러 올라가며 읽는다.
     *
     * <p>id 를 두 번째 키로 두는 이유: 같은 순간에 남은 두 발화의 앞뒤가 <b>정해져야</b> 한다.
     * 잘라내기가 시각이 아니라 <i>자리</i>로 끊으므로(이 차례가 곧 그 자리다), 동률이 매번 다르게
     * 풀리면 같은 지점을 눌러도 걷어내지는 범위가 달라진다.
     */
    Page<ChatMessage> findBySessionIdOrderByCreatedAtDescMessageIdDesc(String sessionId, Pageable pageable);

    List<ChatMessage> findBySessionIdOrderByCreatedAtAscMessageIdAsc(String sessionId);

    long countBySessionId(String sessionId);

    // 철회 표시는 비어 있는 행에만 적는다 — 두 번 눌러도, 두 요청이 겹쳐도 처음 철회한 시각이 남고 돌려준 수는 새로 철회한 발화만 센다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuviChatMessage m SET m.retractedAt = :retractedAt"
         + " WHERE m.messageId IN :messageIds AND m.retractedAt IS NULL")
    int markRetracted(@Param("messageIds") List<Long> messageIds, @Param("retractedAt") LocalDateTime retractedAt);

    /** 이미 표시가 선 행은 덮지 않는다 — 기동 보정이 새 코드가 먼저 적은 표시를 지우지 않게 한다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuviChatMessage m SET m.opensTurnWorkflowId = :workflowId"
         + " WHERE m.messageId = :messageId AND m.opensTurnWorkflowId IS NULL")
    int markOpensTurn(@Param("messageId") Long messageId, @Param("workflowId") String workflowId);

    /** {@code since} 이후에 남은 말이 있는지 — 대화 보관 기간 정리가 그 대화가 아직 이어지는지 가른다. */
    boolean existsBySessionIdAndCreatedAtGreaterThanEqual(String sessionId, LocalDateTime since);

    @Query("SELECT m.messageId FROM QuviChatMessage m WHERE m.sessionId = :sessionId")
    List<Long> findIdsBySessionId(@Param("sessionId") String sessionId);

    @Modifying
    @Query("DELETE FROM QuviChatMessage m WHERE m.sessionId = :sessionId")
    int deleteAllBySessionId(@Param("sessionId") String sessionId);
}
