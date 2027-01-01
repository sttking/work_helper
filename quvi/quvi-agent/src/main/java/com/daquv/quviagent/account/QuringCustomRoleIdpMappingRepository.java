package com.daquv.quviagent.account;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringCustomRoleIdpMappingRepository extends Repository<QuringCustomRoleIdpMapping, Long> {

    List<QuringCustomRoleIdpMapping> findAll();

    List<QuringCustomRoleIdpMapping> findByCustomRoleId(Long customRoleId);

    QuringCustomRoleIdpMapping save(QuringCustomRoleIdpMapping mapping);

    @Modifying
    @Query("delete from QuringCustomRoleIdpMapping m where m.customRoleId = :customRoleId")
    int deleteByCustomRoleId(@Param("customRoleId") Long customRoleId);
}
