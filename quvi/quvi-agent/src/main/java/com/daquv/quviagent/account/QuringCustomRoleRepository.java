package com.daquv.quviagent.account;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringCustomRoleRepository extends Repository<QuringCustomRole, Long> {

    @Query("select r.customRoleId from QuringCustomRole r, QuringCustomRoleMember m"
            + " where m.customRoleId = r.customRoleId and m.userId = :userId order by r.customRoleId")
    List<Long> idsHeldBy(@Param("userId") String userId);

    List<QuringCustomRole> findAllByOrderByRoleNmAsc();

    Optional<QuringCustomRole> findById(Long customRoleId);

    // 이름은 대소문자를 가리지 않고 하나다 — 칸의 UNIQUE 는 대소문자를 가리는 DBMS 도 있어 앱이 먼저 본다.
    @Query("select r from QuringCustomRole r where lower(r.roleNm) = lower(:name)")
    List<QuringCustomRole> findByNameIgnoreCase(@Param("name") String name);

    QuringCustomRole saveAndFlush(QuringCustomRole role);
}
