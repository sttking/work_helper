package com.daquv.quvi.repository;

import com.daquv.quvi.entity.McpAuthState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Repository
public interface McpAuthStateRepository extends JpaRepository<McpAuthState, String> {

    // 벌크 delete 인 이유: 파생 deleteBy 는 행을 읽어 하나씩 지우므로, 두 instance 가 같은 만료 행을 함께 지우면
    // 늦은 쪽이 row count 0 으로 실패해 그 사람의 authorize 가 깨진다.
    @Transactional
    @Modifying
    @Query("DELETE FROM McpAuthState s WHERE s.expiresAt < :cutoff")
    int deleteByExpiresAtBefore(@Param("cutoff") LocalDateTime cutoff);

    @Transactional
    @Modifying
    @Query("DELETE FROM McpAuthState s WHERE s.mcpServerId = :mcpServerId")
    int deleteByMcpServerId(@Param("mcpServerId") Long mcpServerId);

    /** 1 이면 이 호출이 consent ticket 의 대기 행을 지웠다 — 0 이면 이미 쓰였거나 만료돼 걷혔다. */
    @Transactional
    @Modifying
    @Query("DELETE FROM McpAuthState s WHERE s.state = :state AND s.userId = :userId AND s.mcpServerId = :mcpServerId")
    int consumeConsentTicket(@Param("state") String state, @Param("userId") String userId,
                             @Param("mcpServerId") Long mcpServerId);

    /** 1 이면 이 호출이 state 를 지웠다 — 0 이면 이미 쓰였거나 걷혔다. */
    @Transactional
    @Modifying
    @Query("DELETE FROM McpAuthState s WHERE s.state = :state")
    int consumeState(@Param("state") String state);

    void deleteByUserId(String userId);
}
