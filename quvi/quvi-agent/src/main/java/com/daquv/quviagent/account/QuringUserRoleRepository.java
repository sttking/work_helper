package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringUserRoleRepository extends Repository<QuringUserRole, Long> {

    List<QuringUserRole> findByUserId(String userId);

    @Query("select count(distinct r.userId) from QuringUserRole r, QuringUser u"
            + " where r.userId = u.userId and u.deletedAt is null and r.role = :role")
    long countHolders(@Param("role") Role role);

    @Query("select distinct r.userId from QuringUserRole r, QuringUser u"
            + " where r.userId = u.userId and u.deletedAt is null and r.role in :roles order by r.userId")
    List<String> findLiveHolders(@Param("roles") Collection<Role> roles);

    @Query("select r from QuringUserRole r where r.userId in :userIds")
    List<QuringUserRole> findByUserIds(@Param("userIds") Collection<String> userIds);

    QuringUserRole save(QuringUserRole role);

    @Modifying
    @Query("delete from QuringUserRole r where r.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);

    @Modifying
    @Query("delete from QuringUserRole r where r.userId = :userId and r.source = :source")
    int deleteBySource(@Param("userId") String userId, @Param("source") RoleSource source);
}
