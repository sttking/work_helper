package com.daquv.quviagent.apps;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAppReportVersionRepository extends Repository<QuringAppReportVersion, QuringAppReportVersionId> {

    QuringAppReportVersion saveAndFlush(QuringAppReportVersion version);

    Optional<QuringAppReportVersion> findFirstByAppIdOrderByVersionNoDesc(String appId);

    List<QuringAppReportVersion> findByAppIdOrderByVersionNoDesc(String appId);

    Optional<QuringAppReportVersion> findByAppIdAndVersionNo(String appId, Long versionNo);

    /** 번호가 {@code oldestKept} 보다 앞인 줄 — 배포가 정한 수 밖으로 밀려난 것. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringAppReportVersion v WHERE v.appId = :app AND v.versionNo < :oldestKept")
    int deleteOlderThan(@Param("app") String appId, @Param("oldestKept") Long oldestKept);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringAppReportVersion v WHERE v.appId = :app")
    int deleteByApp(@Param("app") String appId);
}
