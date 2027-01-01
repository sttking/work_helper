package com.daquv.quviagent.group;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringUserAttributeRepository extends Repository<QuringUserAttribute, Long> {

    @Query("select a from QuringUserAttribute a where a.userId = :userId order by a.name, a.source, a.valueNo")
    List<QuringUserAttribute> findByUserId(@Param("userId") String userId);

    @Query("select a from QuringUserAttribute a where a.userId in :userIds")
    List<QuringUserAttribute> findByUserIds(@Param("userIds") Collection<String> userIds);

    @Query("select a from QuringUserAttribute a where a.name in :names")
    List<QuringUserAttribute> findByNames(@Param("names") Collection<String> names);

    QuringUserAttribute save(QuringUserAttribute attribute);

    @Modifying
    @Query("delete from QuringUserAttribute a where a.userId = :userId and a.name = :name and a.source = :source")
    int deleteName(@Param("userId") String userId, @Param("name") String name,
                   @Param("source") AttributeSource source);

    @Modifying
    @Query("delete from QuringUserAttribute a where a.userId = :userId and a.source = :source")
    int deleteSource(@Param("userId") String userId, @Param("source") AttributeSource source);

    @Modifying
    @Query("delete from QuringUserAttribute a where a.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
