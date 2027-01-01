package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ReportViewerSlot;
import com.daquv.quvi.entity.ReportViewerSlotId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

// 읽기는 값만 낸다 — 아래 쓰기가 호출자 트랜잭션의 영속성 컨텍스트를 비우지 않아도 된다.
public interface ReportViewerSlotRepository extends Repository<ReportViewerSlot, ReportViewerSlotId> {

    boolean existsByReportIdAndUserId(Long reportId, String userId);

    @Query("SELECT s.srcStamp FROM ReportViewerSlot s WHERE s.reportId = :reportId AND s.userId = :userId")
    String srcStampOf(@Param("reportId") Long reportId, @Param("userId") String userId);

    @Query("SELECT s.writtenAt FROM ReportViewerSlot s WHERE s.reportId = :reportId AND s.userId = :userId")
    LocalDateTime writtenAtOf(@Param("reportId") Long reportId, @Param("userId") String userId);

    @Query("SELECT s.accessNotices FROM ReportViewerSlot s WHERE s.reportId = :reportId AND s.userId = :userId")
    String accessNoticesOf(@Param("reportId") Long reportId, @Param("userId") String userId);

    @Query("SELECT s.userId FROM ReportViewerSlot s WHERE s.reportId = :reportId")
    List<String> findUserIds(@Param("reportId") Long reportId);

    /** 행마다 {reportId, userId} — 대소문자를 가리지 않는 collation 에서는 표기만 다른 id 의 행도 온다. */
    @Query("SELECT s.reportId, s.userId FROM ReportViewerSlot s WHERE s.userId = :userId")
    List<Object[]> findPairsByUserId(@Param("userId") String userId);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ReportViewerSlot s SET s.srcStamp = :srcStamp, s.writtenAt = :at, s.accessNotices = :notices"
            + " WHERE s.reportId = :reportId AND s.userId = :userId")
    int update(@Param("reportId") Long reportId, @Param("userId") String userId,
               @Param("srcStamp") String srcStamp, @Param("at") LocalDateTime at, @Param("notices") String notices);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO ReportViewerSlot (reportId, userId, srcStamp, writtenAt, accessNotices)"
            + " VALUES (:reportId, :userId, :srcStamp, :at, :notices)")
    int insert(@Param("reportId") Long reportId, @Param("userId") String userId,
               @Param("srcStamp") String srcStamp, @Param("at") LocalDateTime at, @Param("notices") String notices);

    // 기동 보정(ReportAccessNoticesColumnMigration)용 — 새 코드가 먼저 적은 값은 덮지 않는다. 행이 없으면 0.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ReportViewerSlot s SET s.accessNotices = :notices"
            + " WHERE s.reportId = :reportId AND s.userId = :userId AND s.accessNotices IS NULL")
    int setAccessNoticesIfAbsent(@Param("reportId") Long reportId, @Param("userId") String userId,
                                 @Param("notices") String notices);

    // 기동 보정용 — 지문을 비운 칸은 낡은 것이 되어 다음 열람이 그 사람 권한으로 다시 채운다.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ReportViewerSlot s SET s.srcStamp = NULL WHERE s.reportId = :reportId AND s.userId = :userId")
    int forgetSrcStamp(@Param("reportId") Long reportId, @Param("userId") String userId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReportViewerSlot s WHERE s.reportId = :reportId")
    int deleteByReportId(@Param("reportId") Long reportId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReportViewerSlot s WHERE s.reportId = :reportId AND s.userId = :userId")
    int delete(@Param("reportId") Long reportId, @Param("userId") String userId);
}
