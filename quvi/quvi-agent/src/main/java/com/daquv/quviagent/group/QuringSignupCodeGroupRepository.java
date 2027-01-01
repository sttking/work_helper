package com.daquv.quviagent.group;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringSignupCodeGroupRepository
        extends Repository<QuringSignupCodeGroup, QuringSignupCodeGroup.Key> {

    List<QuringSignupCodeGroup> findBySignupCodeId(Long signupCodeId);

    @Query("select c from QuringSignupCodeGroup c where c.signupCodeId in :codeIds")
    List<QuringSignupCodeGroup> findBySignupCodeIds(@Param("codeIds") Collection<Long> codeIds);

    QuringSignupCodeGroup save(QuringSignupCodeGroup row);

    @Modifying
    @Query("delete from QuringSignupCodeGroup c where c.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") Long groupId);
}
