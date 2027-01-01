package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SavedSql;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SavedSqlRepository extends JpaRepository<SavedSql, Long> {

    Optional<SavedSql> findByBookmarkIdAndUserId(Long bookmarkId, String userId);

    /**
     * 그 Universe 에서 이 사람에게 보이는 것 — 자기 것과 Universe 에 열린 것.
     *
     * <p>두 갈래를 한 쿼리로 두는 이유: 공유물의 소유자는 남이라 소유자 조건으로는 안 잡히고,
     * 그렇다고 Universe 전체를 주면 남의 개인 저장물이 함께 샌다.
     *
     * <p>source 를 함께 거는 것은 종전과 같다 — 보고서가 자동 생성한 행은 같은 테이블·같은
     * user_id 에 있어서, 안 가르면 저장한 적 없는 dataset 이 목록에 쏟아진다.
     */
    @Query("SELECT b FROM SavedSql b "
            + "WHERE b.universeId = :universeId AND b.source = :source "
            + "AND (b.userId = :userId OR b.visibility = :sharedVisibility) "
            + "ORDER BY b.createdAt DESC")
    List<SavedSql> findVisibleToUser(@Param("universeId") Long universeId,
                                        @Param("userId") String userId,
                                        @Param("source") String source,
                                        @Param("sharedVisibility") String sharedVisibility);

    /** 계정 삭제용 — Universe 를 가리지 않고 그 사람 소유의 한 출처 전부. */
    List<SavedSql> findByUserIdAndSource(String userId, String source);

    /** Universe 해체용 — 소유자·출처를 가리지 않고 그 Universe 의 Saved SQL 전부. */
    List<SavedSql> findByUniverseId(Long universeId);

    /** 한 turn 의 답을 저장한 것 — Prospector 가 사용자가 남긴 판을 읽는다. */
    List<SavedSql> findByWorkflowId(String workflowId);

    @Query("SELECT b.coordinateChecked FROM SavedSql b WHERE b.bookmarkId = :bookmarkId")
    Boolean coordinateCheckedOf(@Param("bookmarkId") Long bookmarkId);

    @Query("SELECT b.madeByReportId FROM SavedSql b WHERE b.bookmarkId = :bookmarkId")
    Long madeByReportIdOf(@Param("bookmarkId") Long bookmarkId);

    // 아래 UPDATE 문은 수정 시각을 움직이지 않는다 — 기록일 뿐 저장물을 고친 것이 아니다. 비우지 않는다(clear): 보고서 저장처럼
    // 다른 entity 를 쥔 트랜잭션 안에서 불린다. 읽는 쪽은 위의 값 조회로 DB 를 읽는다.
    @Modifying(flushAutomatically = true)
    @Query("UPDATE SavedSql b SET b.coordinateChecked = :checked WHERE b.bookmarkId = :bookmarkId")
    int setCoordinateChecked(@Param("bookmarkId") Long bookmarkId, @Param("checked") Boolean checked);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE SavedSql b SET b.madeByReportId = :reportId WHERE b.bookmarkId = :bookmarkId")
    int setMadeByReportId(@Param("bookmarkId") Long bookmarkId, @Param("reportId") Long reportId);

    // 기동 보정(SavedSqlOwnedColumnsMigration)용 — 새 코드가 먼저 적은 값은 덮지 않는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.madeByReportId = :reportId "
            + "WHERE b.bookmarkId = :bookmarkId AND b.madeByReportId IS NULL")
    int setMadeByReportIdIfAbsent(@Param("bookmarkId") Long bookmarkId, @Param("reportId") Long reportId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.parameterOrigin = :origin "
            + "WHERE b.bookmarkId = :bookmarkId AND b.parameterOrigin IS NULL")
    int setParameterOriginIfAbsent(@Param("bookmarkId") Long bookmarkId, @Param("origin") String origin);

    // ── Data Endpoint 행 (source=ENDPOINT, endpoint_id 가 선 행) ──

    Optional<SavedSql> findByEndpointId(String endpointId);

    List<SavedSql> findByUserIdAndEndpointIdIsNotNullOrderByCreatedAtAscBookmarkIdAsc(String userId);

    long countByUserIdAndEndpointIdIsNotNull(String userId);

    // endpoint 의 UPDATE 문은 영속 문맥을 비운다 — 같은 트랜잭션이 곧바로 그 행을 다시 읽는다(만든 뒤 승인 상태를 싣는 응답).
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.endpointId = :endpointId WHERE b.bookmarkId = :bookmarkId")
    int assignEndpointId(@Param("bookmarkId") Long bookmarkId, @Param("endpointId") String endpointId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.updatedAt = :at WHERE b.endpointId = :endpointId")
    int touchEndpoint(@Param("endpointId") String endpointId, @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.toolName = :name, b.toolTitle = :title, b.toolDescription = :description "
            + "WHERE b.endpointId = :endpointId")
    int setEndpointTool(@Param("endpointId") String endpointId, @Param("name") String name,
                        @Param("title") String title, @Param("description") String description);

    // 기동 보정(DataEndpointToolMigration)용 — 새 코드가 먼저 적은 설명은 덮지 않는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.toolDescription = :description "
            + "WHERE b.endpointId = :endpointId AND b.toolName IS NOT NULL AND b.toolDescription IS NULL")
    int setEndpointToolDescriptionIfAbsent(@Param("endpointId") String endpointId,
                                           @Param("description") String description);

    @Query("SELECT DISTINCT b.userId FROM SavedSql b WHERE b.endpointId IS NOT NULL AND b.toolName IS NOT NULL")
    List<String> findToolOwners();

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.writeState = :state, b.writeStateSince = :since, b.writeApprovedBy = :approvedBy, "
            + "b.writeApprovedAt = :approvedAt WHERE b.endpointId = :endpointId")
    int setEndpointWrite(@Param("endpointId") String endpointId, @Param("state") String state,
                         @Param("since") LocalDateTime since, @Param("approvedBy") String approvedBy,
                         @Param("approvedAt") LocalDateTime approvedAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.endpointVisibility = :visibility, b.endpointSharedAt = :sharedAt "
            + "WHERE b.endpointId = :endpointId")
    int setEndpointShare(@Param("endpointId") String endpointId, @Param("visibility") String visibility,
                         @Param("sharedAt") LocalDateTime sharedAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SavedSql b SET b.endpointWatermark = :watermark WHERE b.endpointId = :endpointId")
    int setEndpointWatermark(@Param("endpointId") String endpointId, @Param("watermark") String watermark);

    /** 그 Universe 전체에 연 endpoint — 연 순서. */
    @Query("SELECT b FROM SavedSql b WHERE b.universeId = :universeId AND b.endpointId IS NOT NULL "
            + "AND b.endpointVisibility = :visibility ORDER BY b.endpointSharedAt ASC, b.bookmarkId ASC")
    List<SavedSql> findEndpointsSharedIn(@Param("universeId") Long universeId, @Param("visibility") String visibility);
}
