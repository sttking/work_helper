package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringOAuthCodeUseRepository extends Repository<QuringOAuthCodeUse, String> {

    QuringOAuthCodeUse saveAndFlush(QuringOAuthCodeUse use);

    boolean existsById(String codeJti);

    @Modifying
    @Query("delete from QuringOAuthCodeUse u where u.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") LocalDateTime before);
}
