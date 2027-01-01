package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ReportShareTarget;
import com.daquv.quvi.entity.ReportShareTargetId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

public interface ReportShareTargetRepository extends Repository<ReportShareTarget, ReportShareTargetId> {

    @Query("SELECT t.userId FROM ReportShareTarget t WHERE t.reportId = :reportId ORDER BY t.sortOrder, t.userId")
    List<String> findUserIds(@Param("reportId") Long reportId);

    @Query("SELECT COALESCE(MAX(t.sortOrder), -1) FROM ReportShareTarget t WHERE t.reportId = :reportId")
    int lastSortOrder(@Param("reportId") Long reportId);

    /** 행마다 {reportId, userId}. 계약: 부르는 쪽이 {@code reportIds} 를 IN 상한 안으로 나눠 넘긴다. */
    @Query("SELECT t.reportId, t.userId FROM ReportShareTarget t WHERE t.reportId IN :reportIds "
            + "ORDER BY t.sortOrder, t.userId")
    List<Object[]> findPairs(@Param("reportIds") Collection<Long> reportIds);

    /** 행마다 {reportId, userId} — 대소문자를 가리지 않는 collation 에서는 표기만 다른 id 의 행도 온다. */
    @Query("SELECT t.reportId, t.userId FROM ReportShareTarget t WHERE t.userId = :userId ORDER BY t.reportId")
    List<Object[]> findPairsByUserId(@Param("userId") String userId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO ReportShareTarget (reportId, userId, sortOrder) VALUES (:reportId, :userId, :sortOrder)")
    int insert(@Param("reportId") Long reportId, @Param("userId") String userId, @Param("sortOrder") int sortOrder);

    /** 그 계정의 행이 아직 없을 때만 넣는다 — 넣은 행 수. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO ReportShareTarget (reportId, userId, sortOrder) SELECT r.reportId, :userId, :sortOrder "
            + "FROM Report r WHERE r.reportId = :reportId AND NOT EXISTS (SELECT 1 FROM ReportShareTarget t "
            + "WHERE t.reportId = :reportId AND t.userId = :userId)")
    int insertIfAbsent(@Param("reportId") Long reportId, @Param("userId") String userId,
                       @Param("sortOrder") int sortOrder);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReportShareTarget t WHERE t.reportId = :reportId AND t.userId = :userId")
    int delete(@Param("reportId") Long reportId, @Param("userId") String userId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReportShareTarget t WHERE t.reportId = :reportId")
    int deleteByReportId(@Param("reportId") Long reportId);
}
