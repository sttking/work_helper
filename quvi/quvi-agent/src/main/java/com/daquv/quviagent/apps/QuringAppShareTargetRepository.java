package com.daquv.quviagent.apps;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAppShareTargetRepository extends Repository<QuringAppShareTarget, QuringAppShareTarget.Key> {

    QuringAppShareTarget saveAndFlush(QuringAppShareTarget target);

    @Query("select t.userId from QuringAppShareTarget t where t.appId = :appId order by t.sortOrder, t.userId")
    List<String> findUserIds(@Param("appId") String appId);

    @Query("select t from QuringAppShareTarget t where t.appId in :appIds")
    List<QuringAppShareTarget> findByAppIds(@Param("appIds") Collection<String> appIds);

    @Query("select t.appId from QuringAppShareTarget t where t.userId = :userId")
    List<String> findAppIdsByUserId(@Param("userId") String userId);

    @Modifying
    @Query("delete from QuringAppShareTarget t where t.appId = :appId")
    int deleteByAppId(@Param("appId") String appId);

    @Modifying
    @Query("delete from QuringAppShareTarget t where t.appId = :appId and t.userId = :userId")
    int delete(@Param("appId") String appId, @Param("userId") String userId);
}
