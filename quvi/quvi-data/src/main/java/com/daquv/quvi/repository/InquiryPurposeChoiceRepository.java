package com.daquv.quvi.repository;

import com.daquv.quvi.entity.InquiryPurposeChoice;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface InquiryPurposeChoiceRepository extends JpaRepository<InquiryPurposeChoice, Long> {

    long countByUniverseId(Long universeId);

    /** 같은 사람이 같은 목적·사유로 {@code since} 뒤에 고른 줄, 최근 것부터. 사유가 없으면 {@code reason} 을 null 로 넘긴다. */
    @Query("SELECT c FROM InquiryPurposeChoice c WHERE c.universeId = :universeId AND c.userId = :userId"
            + " AND c.purposeCode = :code AND c.chosenAt >= :since"
            + " AND ((:reason IS NULL AND c.reason IS NULL) OR c.reason = :reason)"
            + " ORDER BY c.chosenAt DESC, c.id DESC")
    List<InquiryPurposeChoice> findSame(@Param("universeId") Long universeId, @Param("userId") String userId,
                                        @Param("code") String code, @Param("reason") String reason,
                                        @Param("since") LocalDateTime since, Pageable pageable);

    /**
     * {@link #findSame} 과 같되 아직 어떤 turn 도 어떤 조회 줄도 가리키지 않는 줄만 — 조회마다 받는 Universe 에서 화면이 방금 쓴 줄을
     * 그 조회가 가져가게 한다.
     */
    @Query("SELECT c FROM InquiryPurposeChoice c WHERE c.universeId = :universeId AND c.userId = :userId"
            + " AND c.purposeCode = :code AND c.chosenAt >= :since"
            + " AND ((:reason IS NULL AND c.reason IS NULL) OR c.reason = :reason)"
            + " AND NOT EXISTS (SELECT w.workflowId FROM Workflow w WHERE w.inquiryPurposeChoiceId = c.id)"
            + " AND NOT EXISTS (SELECT i.id FROM InquiryPurposeInquiry i WHERE i.choiceId = c.id)"
            + " ORDER BY c.chosenAt DESC, c.id DESC")
    List<InquiryPurposeChoice> findUnused(@Param("universeId") Long universeId, @Param("userId") String userId,
                                          @Param("code") String code, @Param("reason") String reason,
                                          @Param("since") LocalDateTime since, Pageable pageable);

    // 조건은 비면 건너뛴다 — 빈 칸마다 다른 문장을 짜지 않으려고 한 문장에 둔다.
    @Query(value = "SELECT c FROM InquiryPurposeChoice c WHERE c.universeId = :universeId"
            + " AND c.chosenAt >= :from AND c.chosenAt < :to"
            + " AND (:userId IS NULL OR c.userId = :userId)"
            + " AND (:code IS NULL OR c.purposeCode = :code)"
            + " ORDER BY c.chosenAt DESC, c.id DESC",
            countQuery = "SELECT COUNT(c) FROM InquiryPurposeChoice c WHERE c.universeId = :universeId"
            + " AND c.chosenAt >= :from AND c.chosenAt < :to"
            + " AND (:userId IS NULL OR c.userId = :userId)"
            + " AND (:code IS NULL OR c.purposeCode = :code)")
    Page<InquiryPurposeChoice> search(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                      @Param("to") LocalDateTime to, @Param("userId") String userId,
                                      @Param("code") String code, Pageable pageable);

    /** {@code cutoff} 앞에 고른 줄 중 어떤 turn 도 어떤 조회 줄도 가리키지 않는 것의 id — 보관 기간 정리가 지울 줄이다. */
    @Query("SELECT c.id FROM InquiryPurposeChoice c WHERE c.chosenAt < :cutoff"
            + " AND NOT EXISTS (SELECT 1 FROM Workflow w WHERE w.inquiryPurposeChoiceId = c.id)"
            + " AND NOT EXISTS (SELECT 1 FROM InquiryPurposeInquiry i WHERE i.choiceId = c.id) ORDER BY c.id")
    List<Long> findUnreferencedIdsChosenBefore(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    // 문장에도 나이 조건을 둔다 — 아이디 목록만 받는 삭제가 되면 아무 줄이나 지우는 길이 된다.
    @Modifying
    @Query("DELETE FROM InquiryPurposeChoice c WHERE c.id IN :ids AND c.chosenAt < :cutoff")
    int deleteByIdInAndChosenBefore(@Param("ids") List<Long> ids, @Param("cutoff") LocalDateTime cutoff);
}
