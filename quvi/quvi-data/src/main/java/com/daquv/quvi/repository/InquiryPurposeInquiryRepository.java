package com.daquv.quvi.repository;

import com.daquv.quvi.entity.InquiryPurposeInquiry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface InquiryPurposeInquiryRepository extends JpaRepository<InquiryPurposeInquiry, Long> {

    long countByUniverseId(Long universeId);

    List<InquiryPurposeInquiry> findByChoiceIdInOrderByOccurredAtAscIdAsc(Collection<Long> choiceIds);

    /** 그 사람의 선언 없는 조회, 최근 것부터. */
    @Query(value = "SELECT i FROM InquiryPurposeInquiry i WHERE i.universeId = :universeId AND i.userId = :userId"
            + " AND i.choiceId IS NULL ORDER BY i.occurredAt DESC, i.id DESC",
            countQuery = "SELECT COUNT(i) FROM InquiryPurposeInquiry i WHERE i.universeId = :universeId"
            + " AND i.userId = :userId AND i.choiceId IS NULL")
    Page<InquiryPurposeInquiry> findUndeclaredOf(@Param("universeId") Long universeId, @Param("userId") String userId,
                                                 Pageable pageable);

    /** 기간의 선언 없는 조회, 최근 것부터. 사람을 비우면 거르지 않는다. */
    @Query(value = "SELECT i FROM InquiryPurposeInquiry i WHERE i.universeId = :universeId AND i.choiceId IS NULL"
            + " AND i.occurredAt >= :from AND i.occurredAt < :to AND (:userId IS NULL OR i.userId = :userId)"
            + " ORDER BY i.occurredAt DESC, i.id DESC",
            countQuery = "SELECT COUNT(i) FROM InquiryPurposeInquiry i WHERE i.universeId = :universeId"
            + " AND i.choiceId IS NULL AND i.occurredAt >= :from AND i.occurredAt < :to"
            + " AND (:userId IS NULL OR i.userId = :userId)")
    Page<InquiryPurposeInquiry> findUndeclaredBetween(@Param("universeId") Long universeId,
                                                      @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                                      @Param("userId") String userId, Pageable pageable);

    /** 아직 선언이 없는 줄만 그 고른 기록을 가리키게 한다 — 이미 가리키는 줄은 바꾸지 않는다. 바꾼 줄 수를 돌려준다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InquiryPurposeInquiry i SET i.choiceId = :choiceId WHERE i.id IN :ids AND i.choiceId IS NULL")
    int declare(@Param("ids") Collection<Long> ids, @Param("choiceId") Long choiceId);

    /** {@code cutoff} 앞에 일어난 조회 줄의 id — 보관 기간 정리가 지울 줄이다. */
    @Query("SELECT i.id FROM InquiryPurposeInquiry i WHERE i.occurredAt < :cutoff ORDER BY i.id")
    List<Long> findIdsOccurredBefore(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    // 문장에도 나이 조건을 둔다 — 아이디 목록만 받는 삭제가 되면 아무 줄이나 지우는 길이 된다.
    @Modifying
    @Query("DELETE FROM InquiryPurposeInquiry i WHERE i.id IN :ids AND i.occurredAt < :cutoff")
    int deleteByIdInAndOccurredBefore(@Param("ids") List<Long> ids, @Param("cutoff") LocalDateTime cutoff);
}
