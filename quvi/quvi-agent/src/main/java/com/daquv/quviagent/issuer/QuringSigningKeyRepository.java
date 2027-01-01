package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringSigningKeyRepository extends Repository<QuringSigningKey, String> {

    List<QuringSigningKey> findAllByOrderByCreatedAtDesc();

    QuringSigningKey save(QuringSigningKey key);

    @Modifying
    @Query("delete from QuringSigningKey k where k.status = 'RETIRED' and k.retiredAt < :before")
    int deleteRetiredBefore(@Param("before") LocalDateTime before);
}
