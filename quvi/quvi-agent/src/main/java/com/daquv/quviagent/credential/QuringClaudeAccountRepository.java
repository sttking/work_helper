package com.daquv.quviagent.credential;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface QuringClaudeAccountRepository extends JpaRepository<QuringClaudeAccount, String> {

    List<QuringClaudeAccount> findAllByOrchestratorOrderByCreatedAtAscNameAsc(String orchestrator);

    long countByOrchestrator(String orchestrator);

    // 줄 전체를 저장하지 않고 이 칸만 쓴다 — 다른 인스턴스가 같은 줄의 다른 칸을 쓰는 중이어도 덮지 않는다.
    @Modifying
    @Query("UPDATE QuringClaudeAccount a SET a.limitedUntil = :until WHERE a.name = :name")
    int setLimitedUntil(@Param("name") String name, @Param("until") LocalDateTime until);

    // 견주기와 쓰기를 한 문장으로 한다 — 읽고 나서 쓰면 다른 인스턴스가 그사이 잡은 보류를 덮는다.
    @Modifying
    @Query("UPDATE QuringClaudeAccount a SET a.limitedUntil = :until WHERE a.name = :name "
            + "AND (a.limitedUntil IS NULL OR a.limitedUntil < :until)")
    int extendLimitedUntil(@Param("name") String name, @Param("until") LocalDateTime until);

    @Modifying
    @Query("UPDATE QuringClaudeAccount a SET a.limitedUntil = NULL WHERE a.name = :name AND a.limitedUntil = :seen")
    int clearLimitedUntil(@Param("name") String name, @Param("seen") LocalDateTime seen);

    @Modifying
    @Query("UPDATE QuringClaudeAccount a SET a.pausedAt = :at WHERE a.name = :name")
    int setPausedAt(@Param("name") String name, @Param("at") LocalDateTime at);

    @Modifying
    @Query("UPDATE QuringClaudeAccount a SET a.email = :email WHERE a.name = :name")
    int setEmail(@Param("name") String name, @Param("email") String email);

    @Modifying
    @Query("UPDATE QuringClaudeAccount a SET a.primaryPercent = :percent, a.primaryResetAt = :resetAt, "
            + "a.primaryMinutes = :minutes, a.primaryReadAt = :readAt WHERE a.name = :name")
    int setPrimaryUsage(@Param("name") String name, @Param("percent") Integer percent, @Param("resetAt") LocalDateTime resetAt,
            @Param("minutes") Integer minutes, @Param("readAt") LocalDateTime readAt);

    @Modifying
    @Query("UPDATE QuringClaudeAccount a SET a.secondaryPercent = :percent, a.secondaryResetAt = :resetAt, "
            + "a.secondaryMinutes = :minutes, a.secondaryReadAt = :readAt WHERE a.name = :name")
    int setSecondaryUsage(@Param("name") String name, @Param("percent") Integer percent, @Param("resetAt") LocalDateTime resetAt,
            @Param("minutes") Integer minutes, @Param("readAt") LocalDateTime readAt);
}
