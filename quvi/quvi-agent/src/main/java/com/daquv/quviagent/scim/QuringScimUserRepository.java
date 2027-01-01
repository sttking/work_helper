package com.daquv.quviagent.scim;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringScimUserRepository extends Repository<QuringScimUser, String> {

    Optional<QuringScimUser> findById(String userId);

    @Query("select u from QuringScimUser u where u.userId in :ids")
    List<QuringScimUser> findByIds(@Param("ids") Collection<String> userIds);

    @Query("select u from QuringScimUser u where u.externalId = :externalId order by u.userId")
    List<QuringScimUser> findByExternalId(@Param("externalId") String externalId);

    QuringScimUser save(QuringScimUser user);

    @Modifying
    @Query("delete from QuringScimUser u where u.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
