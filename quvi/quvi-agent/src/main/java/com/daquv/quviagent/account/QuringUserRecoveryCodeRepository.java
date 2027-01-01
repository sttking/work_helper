package com.daquv.quviagent.account;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringUserRecoveryCodeRepository
        extends Repository<QuringUserRecoveryCode, QuringUserRecoveryCode.Key> {

    QuringUserRecoveryCode save(QuringUserRecoveryCode code);

    long countByUserId(String userId);

    // 지운 쪽이 그 코드를 쓴 것이다 — 같은 코드를 두 요청이 내도 1 은 하나에게만 간다.
    @Modifying
    @Query("delete from QuringUserRecoveryCode c where c.userId = :userId and c.codeHash = :hash")
    int consume(@Param("userId") String userId, @Param("hash") String hash);

    @Modifying
    @Query("delete from QuringUserRecoveryCode c where c.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
