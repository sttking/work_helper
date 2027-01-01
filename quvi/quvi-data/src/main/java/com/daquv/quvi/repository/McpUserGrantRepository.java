package com.daquv.quvi.repository;

import com.daquv.quvi.entity.McpUserGrant;
import com.daquv.quvi.entity.McpUserGrantId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface McpUserGrantRepository extends JpaRepository<McpUserGrant, McpUserGrantId> {

    Optional<McpUserGrant> findByUserIdAndMcpServerId(String userId, Long mcpServerId);

    long deleteByMcpServerId(Long mcpServerId);

    void deleteByUserId(String userId);

    long countByMcpServerId(Long mcpServerId);
}
