package com.daquv.quviagent.pccall;

import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface QuringPcGrantRepository extends JpaRepository<QuringPcGrant, QuringPcGrant.Key> {

    /** 새것부터. 그 사람이 나간(지운) 대화의 것은 쓰일 곳이 없어 빠진다. */
    @Query("SELECT g FROM QuringPcGrant g WHERE g.userId = :user AND g.endedAt IS NULL AND NOT EXISTS (SELECT 1 FROM"
            + " QuringSessionMember m WHERE m.sessionId = g.sessionId AND m.memberId = g.userId AND m.leftAt IS NOT NULL)"
            + " ORDER BY g.givenAt DESC")
    List<QuringPcGrant> standingOf(@Param("user") String user);

    List<QuringPcGrant> findByEndedAtIsNull();

    List<QuringPcGrant> findByUserIdAndSessionIdAndEndedAtIsNull(String userId, String sessionId);

    @Query("SELECT g.grantId FROM QuringPcGrant g WHERE g.userId = :user AND g.endReason <> :except ORDER BY g.endedAt DESC")
    List<String> endedOf(@Param("user") String user, @Param("except") String except, Pageable page);

    @Query("SELECT g.grantId FROM QuringPcGrant g WHERE g.userId = :user AND g.endReason <> :except AND g.grantId IN :ids")
    List<String> endedAmong(@Param("user") String user, @Param("except") String except, @Param("ids") Collection<String> ids);

    @Modifying
    @Query("DELETE FROM QuringPcGrant g WHERE g.userId = :user")
    int deleteByUserId(@Param("user") String user);
}
