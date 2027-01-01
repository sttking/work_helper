package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Report;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ReportRepository extends JpaRepository<Report, Long> {

    /** 계정 삭제용 — Universe 를 가리지 않고 그 사람 소유 전부. */
    List<Report> findByUserId(String userId);

    /** 그 SQL 저장물을 기준 출처로 무는 보고서 — 저장물을 지울 때 참조를 app 이 직접 비운다. */
    List<Report> findByBookmarkId(Long bookmarkId);

    /**
     * 소유 목록 — 쓰기 경로가 고를 대상을 준다. 공유된 남의 보고서는 <b>여기 안 들어온다</b>:
     * 공유는 읽는 폭만 넓히므로, 고르면 곧 고치게 되는 자리에서는 보이면 안 된다.
     */
    List<Report> findByUserIdAndUniverseIdOrderByCreatedAtDesc(String userId, Long universeId);

    /**
     * 그 Universe 에서 이 사람에게 <b>보이는</b> 것 중 행만으로 판정되는 두 갈래 — 자기 것과 Universe 에 열린 것.
     * 셋째 갈래인 지정 공유는 받는 사람이 다른 표에 있어 여기서 가리지 않는다. "보인다" 의 정의는
     * 그래서 {@code ReportAccessPolicy} 에 있다 — 읽기 게이트는 이 쿼리를 직접 부르지 말고 그쪽을 지난다.
     *
     * <p>두 갈래를 한 쿼리로 두는 이유: 공유물의 소유자는 남이라 소유자 조건으로는 안 잡히고,
     * 그렇다고 Universe 전체를 주면 남의 개인 보고서가 함께 샌다.
     */
    @Query("SELECT r FROM Report r "
            + "WHERE r.universeId = :universeId "
            + "AND (r.userId = :userId OR r.visibility = :sharedVisibility) "
            + "ORDER BY r.createdAt DESC")
    List<Report> findVisibleToUser(@Param("universeId") Long universeId,
                                         @Param("userId") String userId,
                                         @Param("sharedVisibility") String sharedVisibility);

    /** 위 목록의 단건 형제 — 읽기 경로가 하나를 집어올 때 쓴다(보이는 조건은 같다). */
    @Query("SELECT r FROM Report r "
            + "WHERE r.reportId = :reportId AND r.universeId = :universeId "
            + "AND (r.userId = :userId OR r.visibility = :sharedVisibility)")
    Optional<Report> findVisibleToUser(@Param("reportId") Long reportId,
                                             @Param("universeId") Long universeId,
                                             @Param("userId") String userId,
                                             @Param("sharedVisibility") String sharedVisibility);

    /** Universe 해체용 — 소유자를 가리지 않고 그 Universe 의 리포트 전부. */
    List<Report> findByUniverseId(Long universeId);

    /** 위 둘의 단건 형제 — 자동 갱신의 상세 진입이 목록과 같은 폭을 쓴다. */
    Optional<Report> findByReportIdAndUniverseId(Long reportId, Long universeId);

    /** 그 Universe 에서 남이 지정 공유로 연 것 — 받는 사람인지는 부른 쪽이 가린다. */
    List<Report> findByUniverseIdAndVisibilityAndUserIdNot(Long universeId, String visibility,
                                                                  String userId);

    Optional<Report> findByReportIdAndUserIdAndUniverseId(Long reportId, String userId,
                                                               Long universeId);

    /** 계약: 부르는 쪽이 {@code reportIds} 를 IN 상한 안으로 나눠 넘긴다. */
    @Query("SELECT r.reportId FROM Report r WHERE r.reportId IN :reportIds")
    List<Long> findExistingIds(@Param("reportIds") Collection<Long> reportIds);

    @Query("SELECT r.snapshotWrittenAt FROM Report r WHERE r.reportId = :reportId")
    LocalDateTime snapshotWrittenAtOf(@Param("reportId") Long reportId);

    // 수정 시각을 움직이지 않는다 — 스냅샷이 바뀐 것이지 보고서를 고친 것이 아니다. 비우지 않는다(clear): 보고서 저장처럼 다른 entity 를
    // 쥔 트랜잭션 안에서 불린다.
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Report r SET r.snapshotWrittenAt = :at WHERE r.reportId = :reportId")
    int setSnapshotWrittenAt(@Param("reportId") Long reportId, @Param("at") LocalDateTime at);

    // setSnapshotWrittenAt 과 같은 까닭으로 수정 시각을 움직이지 않고 비우지 않는다.
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Report r SET r.snapshotWrittenAt = :at, r.accessNotices = :notices WHERE r.reportId = :reportId")
    int setSnapshot(@Param("reportId") Long reportId, @Param("at") LocalDateTime at, @Param("notices") String notices);

    @Query("SELECT r.accessNotices FROM Report r WHERE r.reportId = :reportId")
    String accessNoticesOf(@Param("reportId") Long reportId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE Report r SET r.accessNotices = :notices WHERE r.reportId = :reportId")
    int setAccessNotices(@Param("reportId") Long reportId, @Param("notices") String notices);

    // 기동 보정(ReportAccessNoticesColumnMigration)용 — 새 코드가 먼저 적은 값은 덮지 않는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Report r SET r.accessNotices = :notices WHERE r.reportId = :reportId AND r.accessNotices IS NULL")
    int setAccessNoticesIfAbsent(@Param("reportId") Long reportId, @Param("notices") String notices);

    // 수정 시각을 움직이지 않고 비우지 않는다 — setSnapshotWrittenAt 과 같은 까닭이다. 보고서가 없으면 0.
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Report r SET r.agentSaved = :saved, r.agentTriggerId = :triggerId WHERE r.reportId = :reportId")
    int setAgentSaved(@Param("reportId") Long reportId, @Param("saved") Boolean saved,
                      @Param("triggerId") String triggerId);

    @Query("SELECT COUNT(r) FROM Report r WHERE r.reportId = :reportId AND r.agentSaved = :saved")
    long countAgentSaved(@Param("reportId") Long reportId, @Param("saved") Boolean saved);

    @Query("SELECT MAX(r.reportId) FROM Report r WHERE r.agentTriggerId = :triggerId")
    Long latestAgentSaveOf(@Param("triggerId") String triggerId);

    // 기동 보정(ReportAgentSaveAndShareTablesMigration)용 — 새 코드가 먼저 적은 표시는 덮지 않는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Report r SET r.agentSaved = :saved, r.agentTriggerId = :triggerId"
            + " WHERE r.reportId = :reportId AND r.agentSaved IS NULL")
    int setAgentSavedIfAbsent(@Param("reportId") Long reportId, @Param("saved") Boolean saved,
                              @Param("triggerId") String triggerId);

    // 기동 보정(ReportSnapshotWrittenColumnMigration)용 — 새 코드가 먼저 적은 값은 덮지 않는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Report r SET r.snapshotWrittenAt = :at WHERE r.reportId = :reportId AND r.snapshotWrittenAt IS NULL")
    int setSnapshotWrittenAtIfAbsent(@Param("reportId") Long reportId, @Param("at") LocalDateTime at);
}
