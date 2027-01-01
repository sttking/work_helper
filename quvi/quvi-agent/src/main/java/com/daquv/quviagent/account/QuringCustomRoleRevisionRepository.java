package com.daquv.quviagent.account;

import java.util.Optional;

import org.springframework.data.repository.Repository;

interface QuringCustomRoleRevisionRepository extends Repository<QuringCustomRoleRevision, String> {

    Optional<QuringCustomRoleRevision> findFirstByCustomRoleIdOrderByRevisionNoDesc(Long customRoleId);

    QuringCustomRoleRevision saveAndFlush(QuringCustomRoleRevision revision);
}
