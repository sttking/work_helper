package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringMcpOAuthGrantRepository extends Repository<QuringMcpOAuthGrant, String> {

    QuringMcpOAuthGrant save(QuringMcpOAuthGrant grant);

    // 내민 refresh 가 지금 것일 때만 돈다 — 같은 refresh 를 두 인스턴스가 동시에 받아도 하나만 1 을 받는다.
    @Modifying
    @Query("update QuringMcpOAuthGrant g set g.refreshJti = :next, g.lastUsedAt = :now"
            + " where g.grantId = :grantId and g.userId = :userId and g.refreshJti = :presented")
    int rotate(@Param("grantId") String grantId, @Param("userId") String userId,
               @Param("presented") String presented, @Param("next") String next, @Param("now") LocalDateTime now);

    List<QuringMcpOAuthGrant> findByUserId(String userId);

    @Modifying
    @Query("delete from QuringMcpOAuthGrant g where g.grantId = :grantId")
    int deleteByGrantId(@Param("grantId") String grantId);

    // 사람을 함께 건다 — 남의 grant id 를 알아도 지우지 못한다.
    @Modifying
    @Query("delete from QuringMcpOAuthGrant g where g.grantId = :grantId and g.userId = :userId")
    int deleteOwn(@Param("grantId") String grantId, @Param("userId") String userId);

    @Modifying
    @Query("delete from QuringMcpOAuthGrant g where g.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
