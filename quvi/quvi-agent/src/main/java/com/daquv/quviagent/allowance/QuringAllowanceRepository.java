package com.daquv.quviagent.allowance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface QuringAllowanceRepository extends JpaRepository<QuringAllowance, String> {

    List<QuringAllowance> findByScopeHashAndEndedAtIsNull(String scopeHash);

    /** 새것부터. 그 사람이 나간(지운) 대화의 것은 쓰일 곳이 없어 빠진다. */
    @Query("SELECT a FROM QuringAllowance a WHERE a.userId = :user AND a.endedAt IS NULL AND NOT EXISTS (SELECT 1 FROM"
            + " QuringSessionMember m WHERE m.sessionId = a.sessionId AND m.memberId = a.userId AND m.leftAt IS NOT NULL)"
            + " ORDER BY a.givenAt DESC")
    List<QuringAllowance> standingOf(@Param("user") String user);

    List<QuringAllowance> findByEndedAtIsNull();

    List<QuringAllowance> findByServerNameAndHostAndEndedAtIsNull(String serverName, String host);

    List<QuringAllowance> findByUserIdAndServerNameAndEndedAtIsNull(String userId, String serverName);

    List<QuringAllowance> findByUserIdAndSessionIdAndEndedAtIsNull(String userId, String sessionId);

    @Modifying
    @Query("DELETE FROM QuringAllowance a WHERE a.userId = :user")
    int deleteByUserId(@Param("user") String user);
}
