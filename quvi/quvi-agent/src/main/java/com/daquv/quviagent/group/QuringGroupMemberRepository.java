package com.daquv.quviagent.group;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringGroupMemberRepository extends Repository<QuringGroupMember, QuringGroupMember.Key> {

    List<QuringGroupMember> findByUserId(String userId);

    List<QuringGroupMember> findByGroupId(Long groupId);

    @Query("select m from QuringGroupMember m where m.groupId in :groupIds")
    List<QuringGroupMember> findByGroupIds(@Param("groupIds") Collection<Long> groupIds);

    @Query("select m from QuringGroupMember m where m.userId in :userIds")
    List<QuringGroupMember> findByUserIds(@Param("userIds") Collection<String> userIds);

    QuringGroupMember save(QuringGroupMember member);

    @Modifying
    @Query("delete from QuringGroupMember m where m.groupId = :groupId and m.userId = :userId and m.source = :source")
    int deleteOne(@Param("groupId") Long groupId, @Param("userId") String userId,
                  @Param("source") MemberSource source);

    @Modifying
    @Query("delete from QuringGroupMember m where m.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") Long groupId);

    @Modifying
    @Query("delete from QuringGroupMember m where m.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
