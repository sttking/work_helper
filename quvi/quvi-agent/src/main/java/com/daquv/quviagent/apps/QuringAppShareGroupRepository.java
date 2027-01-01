package com.daquv.quviagent.apps;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAppShareGroupRepository extends Repository<QuringAppShareGroup, QuringAppShareGroup.Key> {

    QuringAppShareGroup saveAndFlush(QuringAppShareGroup group);

    @Query("select g.groupId from QuringAppShareGroup g where g.appId = :appId order by g.sortOrder, g.groupId")
    List<Long> findGroupIds(@Param("appId") String appId);

    @Query("select g from QuringAppShareGroup g where g.appId in :appIds")
    List<QuringAppShareGroup> findByAppIds(@Param("appIds") Collection<String> appIds);

    @Query("select g.appId from QuringAppShareGroup g where g.groupId = :groupId")
    List<String> findAppIdsByGroupId(@Param("groupId") Long groupId);

    @Modifying
    @Query("delete from QuringAppShareGroup g where g.appId = :appId")
    int deleteByAppId(@Param("appId") String appId);

    @Modifying
    @Query("delete from QuringAppShareGroup g where g.appId = :appId and g.groupId = :groupId")
    int delete(@Param("appId") String appId, @Param("groupId") Long groupId);
}
