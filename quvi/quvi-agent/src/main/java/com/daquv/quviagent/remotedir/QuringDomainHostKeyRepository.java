package com.daquv.quviagent.remotedir;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface QuringDomainHostKeyRepository extends JpaRepository<QuringDomainHostKey, QuringDomainHostKey.Key> {

    List<QuringDomainHostKey> findByDomainName(String domainName);

    @Modifying
    @Query("delete from QuringDomainHostKey k where k.domainName = :domain")
    int forget(@Param("domain") String domain);
}
