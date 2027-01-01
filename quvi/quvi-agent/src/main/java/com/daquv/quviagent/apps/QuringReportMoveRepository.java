package com.daquv.quviagent.apps;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringReportMoveRepository extends Repository<QuringReportMove, Long> {

    QuringReportMove saveAndFlush(QuringReportMove move);

    void delete(QuringReportMove move);

    void flush();

    Optional<QuringReportMove> findByReportId(Long reportId);

    List<QuringReportMove> findByOwnerIdOrderByMovedAtDescMoveIdDesc(String ownerId);

    /** 옮긴 줄의 빠진 것을 바꾼다 — 그 사이 다른 앱을 가리키게 된 줄은 건드리지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringReportMove m SET m.leftOut = :leftOut WHERE m.reportId = :reportId AND m.appId = :appId "
            + "AND m.outcome = :outcome")
    int setLeftOut(@Param("reportId") Long reportId, @Param("appId") String appId,
                   @Param("outcome") QuringReportMove.Outcome outcome, @Param("leftOut") String leftOut);

    default int noteLeftOut(Long reportId, String appId, String leftOut) {
        return setLeftOut(reportId, appId, QuringReportMove.Outcome.CONVERTED, leftOut);
    }
}
