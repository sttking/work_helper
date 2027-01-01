package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ReportDraft;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

// 읽기는 값만 낸다 — 초안을 entity 로 들이지 않으니, 아래 쓰기가 호출자 트랜잭션의 영속성 컨텍스트를 비우지 않아도 된다.
public interface ReportDraftRepository extends Repository<ReportDraft, String> {

    boolean existsByDraftId(String draftId);

    @Query("SELECT d.ownerUserId FROM ReportDraft d WHERE d.draftId = :draftId")
    String ownerOf(@Param("draftId") String draftId);

    @Query("SELECT d.writtenAt FROM ReportDraft d WHERE d.draftId = :draftId")
    LocalDateTime writtenAtOf(@Param("draftId") String draftId);

    /**
     * 이 사람이 쓸 수 있는 초안이면(소유자가 없거나 이 사람) 소유자를 이 사람으로, 쓰기 시각을 {@code at} 으로 — 바꾼 행 수. 소유자가 없는
     * 초안을 둘이 동시에 가지려 하면 이 문장 하나가 한쪽만 고른다. {@code ownerUserId} 가 null 이면 소유자가 없는 초안만 맞는다.
     */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ReportDraft d SET d.ownerUserId = :ownerUserId, d.writtenAt = :at WHERE d.draftId = :draftId"
            + " AND (d.ownerUserId IS NULL OR d.ownerUserId = :ownerUserId)")
    int touch(@Param("draftId") String draftId, @Param("ownerUserId") String ownerUserId,
              @Param("at") LocalDateTime at);

    /** 이미 있으면 기본키 충돌로 실패한다 — 같은 초안 id 를 처음 쓰는 쪽이 여럿이면 하나만 든다. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO ReportDraft (draftId, ownerUserId, writtenAt) VALUES (:draftId, :ownerUserId, :at)")
    int insert(@Param("draftId") String draftId, @Param("ownerUserId") String ownerUserId,
               @Param("at") LocalDateTime at);

    /** 행마다 {draftId, ownerUserId} — 대소문자를 가리지 않는 collation 에서는 표기만 다른 id 의 초안도 온다. */
    @Query("SELECT d.draftId, d.ownerUserId FROM ReportDraft d WHERE d.ownerUserId = :userId")
    List<Object[]> findByOwner(@Param("userId") String userId);

    /** 마지막 쓰기가 {@code before} 보다 앞선 초안 — 오래된 것부터. */
    @Query("SELECT d.draftId FROM ReportDraft d WHERE d.writtenAt < :before ORDER BY d.writtenAt, d.draftId")
    List<String> findWrittenBefore(@Param("before") LocalDateTime before, Pageable page);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReportDraft d WHERE d.draftId = :draftId")
    int deleteByDraftId(@Param("draftId") String draftId);
}
