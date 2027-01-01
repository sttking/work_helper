package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringUserSecondFactorRepository
        extends Repository<QuringUserSecondFactor, QuringUserSecondFactor.Key> {

    List<QuringUserSecondFactor> findByUserIdAndStatus(String userId, String status);

    List<QuringUserSecondFactor> findAll();

    boolean existsByUserIdAndStatusNot(String userId, String status);

    QuringUserSecondFactor save(QuringUserSecondFactor factor);

    @Query("select f.userId from QuringUserSecondFactor f where f.status = :status and f.userId in :userIds")
    List<String> userIdsWithStatus(@Param("status") String status, @Param("userIds") Collection<String> userIds);

    // 같은 단계의 코드를 두 요청이 동시에 내도 한쪽만 1 을 받는다 — 코드는 한 번만 받는다.
    @Modifying
    @Query("update QuringUserSecondFactor f set f.lastStep = :step"
            + " where f.userId = :userId and f.factorType = :type and f.lastStep < :step")
    int advanceStep(@Param("userId") String userId, @Param("type") String type, @Param("step") long step);

    // 옛 값이 그대로일 때만 바꾼다 — 그 사이 로그인이 올린 last_step 이나 다른 인스턴스가 먼저 옮긴 값을 덮지 않는다.
    @Modifying
    @Query("update QuringUserSecondFactor f set f.secretEnc = :sealed"
            + " where f.userId = :userId and f.factorType = :type and f.secretEnc = :old")
    int replaceSecret(@Param("userId") String userId, @Param("type") String type, @Param("old") String old,
                      @Param("sealed") String sealed);

    @Modifying
    @Query("delete from QuringUserSecondFactor f where f.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
