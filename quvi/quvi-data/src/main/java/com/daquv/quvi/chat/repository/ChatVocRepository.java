package com.daquv.quvi.chat.repository;

import com.daquv.quvi.chat.entity.ChatVoc;
import jakarta.persistence.LockModeType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 계약: {@code universeId} 가 {@code null} 이면 <b>범위 제약 없음</b>(전 범위)이다 — 공집합이
 * 아니다. 범위를 못 가진 요청자를 여기로 보내면 전면 열람이 되므로, 그 판정은 부르기 전에 끝나
 * 있어야 한다.
 */
@Repository
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
public interface ChatVocRepository extends JpaRepository<ChatVoc, Long> {

    /**
     * 신고자 본인 경로 — 아직 안 본 답변 건수. 함정: {@code unread} 는 늘 {@code TRUE} 로 부른다. 컬럼이
     * INT 로 변환되는 속성이라 JPQL 리터럴 {@code true} 대신 파라미터로 넘겨야 컨버터를 확실히 탄다.
     */
    @Query("SELECT COUNT(v) FROM QuviChatVoc v WHERE v.userId = :userId AND v.answerUnread = :unread")
    long countAnswerUnread(@Param("userId") String userId, @Param("unread") Boolean unread);

    /** 신고자 본인 경로 — 신고 Issue 가 있는 신고 중 새 답변 표시가 {@code unread} 인 것. 함정은 {@link #countAnswerUnread} 와 같다. */
    @Query("SELECT v FROM QuviChatVoc v WHERE v.userId = :userId AND v.issueId IS NOT NULL "
            + "AND v.answerUnread = :unread")
    List<ChatVoc> findWithIssueByAnswerUnread(@Param("userId") String userId, @Param("unread") Boolean unread);

    /**
     * 운영자의 답변과 신고자의 답글이 같은 순간에 오면 두 시각의 선후가 뒤섞인다 — 신고 행을 잠가 둘을
     * 줄 세운다. 옛 신고를 옮길 때도 두 기동이 같은 신고를 두 번 옮기지 않게 이 잠금을 쓴다. 벤더중립 — JPA 비관락은 {@code SELECT ... FOR UPDATE} 로 매핑된다.
     *
     * <p>계약: 호출자 트랜잭션 안에서만 의미가 있다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM QuviChatVoc v WHERE v.vocId = :vocId")
    Optional<ChatVoc> lockById(@Param("vocId") Long vocId);

    // 행이 아니라 칸만 읽는다 — 신고 행을 영속성 컨텍스트에 올려 두면 뒤따르는 lockById 가 잠금 전의 옛 값을 돌려준다.
    @Query("SELECT v.issueId FROM QuviChatVoc v WHERE v.vocId = :vocId")
    Optional<Long> findIssueIdByVocId(@Param("vocId") Long vocId);

    @Query("SELECT DISTINCT v.workflowId FROM QuviChatVoc v WHERE v.workflowId IN :ids "
            + "AND (:universeId IS NULL OR v.universeId = :universeId)")
    List<String> findWorkflowIdsWithVoc(@Param("ids") Collection<String> ids,
                                        @Param("universeId") Long universeId);

    // 대화는 발화 쪽에서 잇는다 — 신고의 session 칸은 신고를 보낸 쪽이 채워 비어 있을 수 있다.
    @Query("SELECT DISTINCT v.workflowId FROM QuviChatVoc v WHERE v.workflowId IN "
            + "(SELECT w.workflowId FROM Workflow w WHERE w.sessionId = :sessionId) "
            + "AND (:universeId IS NULL OR v.universeId = :universeId)")
    List<String> findWorkflowIdsWithVocInSession(@Param("sessionId") String sessionId,
                                                 @Param("universeId") Long universeId);

    // 신고자 본인 경로 — 범위가 아니라 신고자로 찾는다. 한 turn 에 여러 건이면 그 id 가 건수만큼 되풀이된다.
    @Query("SELECT v.workflowId FROM QuviChatVoc v WHERE v.userId = :userId AND v.workflowId IN "
            + "(SELECT w.workflowId FROM Workflow w WHERE w.sessionId = :sessionId)")
    List<String> findWorkflowIdsOfReporterInSession(@Param("userId") String userId,
                                                    @Param("sessionId") String sessionId);

    @Query("SELECT v FROM QuviChatVoc v WHERE v.workflowId = :workflowId "
            + "AND (:universeId IS NULL OR v.universeId = :universeId) "
            + "ORDER BY v.registeredAt DESC")
    List<ChatVoc> findByWorkflowId(@Param("workflowId") String workflowId,
                                   @Param("universeId") Long universeId);

    /** 그 범위에서 이 시각 뒤에 남은 VOC — Prospector 가 범위에 새로 든 turn 을 찾는다. */
    List<ChatVoc> findByUniverseIdAndRegisteredAtAfter(Long universeId, LocalDateTime after);

    /** 이 turn 들에 남은 VOC 전부 — Prospector 가 turn 이 범위에 처음 든 때를 찾는다. */
    List<ChatVoc> findByWorkflowIdIn(Collection<String> workflowIds);

    Optional<ChatVoc> findByIssueId(Long issueId);

    /** 아직 Issue 로 옮기지 않은 옛 신고 — 기동이 하나씩 옮긴다. */
    @Query("SELECT v.vocId FROM QuviChatVoc v WHERE v.issueId IS NULL ORDER BY v.vocId")
    List<Long> findIdsWithoutIssue();

    /** 신고자 본인 경로 — 범위가 아니라 신고자로 찾는다. */
    Page<ChatVoc> findByUserIdOrderByRegisteredAtDesc(String userId, Pageable pageable);
}
