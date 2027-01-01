package com.daquv.quviagent.mcp.oauth;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringMcpClientAuthRepository extends Repository<QuringMcpClientAuth, String> {

    QuringMcpClientAuth save(QuringMcpClientAuth auth);

    Optional<QuringMcpClientAuth> findById(String state);

    List<QuringMcpClientAuth> findByStateStartingWith(String prefix);

    // 지운 줄 수로 가른다 — 같은 state 가 두 인스턴스에 동시에 와도 한쪽만 1 을 받는다.
    @Modifying
    @Query("delete from QuringMcpClientAuth a where a.state = :state")
    int consume(@Param("state") String state);

    @Modifying
    @Query("delete from QuringMcpClientAuth a where a.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);

    @Modifying
    @Query("delete from QuringMcpClientAuth a where a.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
