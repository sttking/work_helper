package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringAppConfirmationUseRepository extends Repository<QuringAppConfirmationUse, String> {

    QuringAppConfirmationUse saveAndFlush(QuringAppConfirmationUse use);

    @Modifying
    @Query("delete from QuringAppConfirmationUse u where u.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") LocalDateTime before);
}
