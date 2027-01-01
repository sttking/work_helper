package com.daquv.quviagent.remotedir;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface QuringDomainUserRepository extends JpaRepository<QuringDomainUser, QuringDomainUser.Key> {

    List<QuringDomainUser> findByDomainNameOrderByAddedAtAscUserIdAsc(String domainName);
}
