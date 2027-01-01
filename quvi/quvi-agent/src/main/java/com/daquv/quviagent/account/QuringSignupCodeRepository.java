package com.daquv.quviagent.account;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringSignupCodeRepository extends Repository<QuringSignupCode, Long> {

    Optional<QuringSignupCode> findByCodeHash(String codeHash);

    Optional<QuringSignupCode> findById(Long signupCodeId);

    List<QuringSignupCode> findAllByOrderByCreatedAtDesc();

    List<QuringSignupCode> findByUniverseIdOrderByCreatedAtDesc(Long universeId);

    QuringSignupCode save(QuringSignupCode code);

    // 한도 아래에서만 하나 올린다 — 마지막 한 번을 두 사람이 동시에 써도 한 사람만 1 을 받는다.
    @Modifying
    @Query("update QuringSignupCode c set c.usedCount = c.usedCount + 1 where c.signupCodeId = :id"
            + " and c.usedCount < c.maxUses and c.revokedAt is null and c.expiresAt > :now"
            + " and (c.accountExpiresAt is null or c.accountExpiresAt > :now)")
    int claimOneUse(@Param("id") long id, @Param("now") LocalDateTime now);
}
