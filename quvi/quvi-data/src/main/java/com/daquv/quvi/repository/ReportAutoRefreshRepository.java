package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ReportAutoRefresh;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ReportAutoRefreshRepository extends Repository<ReportAutoRefresh, Long> {

    Optional<ReportAutoRefresh> findByReportId(Long reportId);

    /** 행 잠금은 호출 트랜잭션이 끝날 때까지 간다 — 트랜잭션 밖에서는 부를 수 없다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ReportAutoRefresh p WHERE p.reportId = :reportId")
    Optional<ReportAutoRefresh> lockByReportId(@Param("reportId") Long reportId);

    /** 호출자가 IN 목록을 잘라 부른다 — 한 번에 담을 수 있는 수는 DBMS 마다 다르다. */
    List<ReportAutoRefresh> findByReportIdIn(Collection<Long> reportIds);

    /** 켜진 보고서의 ID 를 {@code after} 다음부터 오름차순으로. */
    @Query("SELECT p.reportId FROM ReportAutoRefresh p WHERE p.enabled = true AND p.reportId > :after"
            + " ORDER BY p.reportId")
    List<Long> findEnabledReportIdsAfter(@Param("after") Long after, Pageable page);

    ReportAutoRefresh save(ReportAutoRefresh row);

    @Transactional
    @Modifying
    @Query("DELETE FROM ReportAutoRefresh p WHERE p.reportId = :reportId")
    int deleteByReportId(@Param("reportId") Long reportId);
}
