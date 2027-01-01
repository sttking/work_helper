package com.daquv.quviagent.account;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface QuringRoleIdpMappingRepository extends Repository<QuringRoleIdpMapping, Long> {

    List<QuringRoleIdpMapping> findAll();

    QuringRoleIdpMapping save(QuringRoleIdpMapping mapping);

    @Modifying
    @Query("delete from QuringRoleIdpMapping m")
    int deleteAllLines();
}
