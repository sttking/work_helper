package com.daquv.quviagent.limit;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface QuringLimitVersionRepository extends JpaRepository<QuringLimitVersion, Long> {

    @Query("SELECT COALESCE(MAX(v.versionNo), 0) FROM QuringLimitVersion v")
    long latest();

    @Query("SELECT COALESCE(MAX(v.versionNo), 0) FROM QuringLimitVersion v WHERE v.changedAt <= :at")
    long latestAt(@Param("at") LocalDateTime at);

    List<QuringLimitVersion> findAllByOrderByVersionNoDesc(Pageable page);

    /** 한도마다 그 번호까지의 마지막 판. */
    @Query("SELECT v FROM QuringLimitVersion v WHERE v.versionNo IN (SELECT MAX(w.versionNo) FROM QuringLimitVersion w"
            + " WHERE w.versionNo <= :no GROUP BY w.limitKind, w.target) ORDER BY v.limitKind, v.target")
    List<QuringLimitVersion> standingAt(@Param("no") long no);

    /** 그 번호까지 판이 없던 한도마다 그 첫 판. */
    @Query("SELECT v FROM QuringLimitVersion v WHERE v.versionNo IN (SELECT MIN(w.versionNo) FROM QuringLimitVersion w"
            + " GROUP BY w.limitKind, w.target HAVING MIN(w.versionNo) > :no) ORDER BY v.limitKind, v.target")
    List<QuringLimitVersion> firstAfter(@Param("no") long no);
}
