package com.daquv.quviagent.account;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringUserIdpIdentityRepository
        extends Repository<QuringUserIdpIdentity, QuringUserIdpIdentity.Key> {

    Optional<QuringUserIdpIdentity> findById(QuringUserIdpIdentity.Key key);

    QuringUserIdpIdentity saveAndFlush(QuringUserIdpIdentity identity);

    boolean existsByIssuerAndUserId(String issuer, String userId);

    @Query("select distinct i.userId from QuringUserIdpIdentity i")
    List<String> findBoundUserIds();

    @Modifying
    @Query("delete from QuringUserIdpIdentity i where i.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
