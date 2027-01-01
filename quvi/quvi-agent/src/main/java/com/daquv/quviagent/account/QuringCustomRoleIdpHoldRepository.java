package com.daquv.quviagent.account;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringCustomRoleIdpHoldRepository extends Repository<QuringCustomRoleIdpHold, Long> {

    List<QuringCustomRoleIdpHold> findByUserId(String userId);

    List<QuringCustomRoleIdpHold> findByCustomRoleId(Long customRoleId);

    QuringCustomRoleIdpHold save(QuringCustomRoleIdpHold hold);

    void delete(QuringCustomRoleIdpHold hold);

    @Modifying
    @Query("delete from QuringCustomRoleIdpHold h where h.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
