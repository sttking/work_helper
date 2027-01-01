package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringCustomRoleMemberRepository extends Repository<QuringCustomRoleMember, Long> {

    List<QuringCustomRoleMember> findByCustomRoleId(Long customRoleId);

    List<QuringCustomRoleMember> findByUserId(String userId);

    QuringCustomRoleMember save(QuringCustomRoleMember member);

    @Query("select m from QuringCustomRoleMember m where m.userId in :userIds")
    List<QuringCustomRoleMember> findByUserIds(@Param("userIds") Collection<String> userIds);

    @Modifying
    @Query("delete from QuringCustomRoleMember m where m.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);

    void delete(QuringCustomRoleMember member);

    void flush();
}
