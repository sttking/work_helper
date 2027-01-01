package com.daquv.quviagent.toolscreen;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringToolScreenVersionRepository extends Repository<QuringToolScreenVersion, QuringToolScreenVersionId> {

    QuringToolScreenVersion saveAndFlush(QuringToolScreenVersion version);

    List<QuringToolScreenVersion> findByScreenIdOrderByVersionNoDesc(String screenId);

    Optional<QuringToolScreenVersion> findByScreenIdAndVersionNo(String screenId, Long versionNo);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringToolScreenVersion v WHERE v.screenId = :id AND v.versionNo = :version")
    int deleteOne(@Param("id") String screenId, @Param("version") Long versionNo);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringToolScreenVersion v WHERE v.screenId = :id")
    int deleteByScreen(@Param("id") String screenId);
}
