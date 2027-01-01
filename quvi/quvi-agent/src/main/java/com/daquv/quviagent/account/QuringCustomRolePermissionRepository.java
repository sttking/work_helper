package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringCustomRolePermissionRepository extends Repository<QuringCustomRolePermission, Long> {

    List<QuringCustomRolePermission> findByCustomRoleIdIn(Collection<Long> customRoleIds);

    List<QuringCustomRolePermission> findByCustomRoleId(Long customRoleId);

    QuringCustomRolePermission save(QuringCustomRolePermission permission);

    @Modifying
    @Query("delete from QuringCustomRolePermission p where p.customRoleId = :customRoleId")
    int deleteByCustomRoleId(@Param("customRoleId") Long customRoleId);
}
