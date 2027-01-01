package com.daquv.quviagent.mcpregistry;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringMcpServerScopeRepository extends Repository<QuringMcpServerScope, Long> {

    List<QuringMcpServerScope> saveAll(Iterable<QuringMcpServerScope> scopes);

    List<QuringMcpServerScope> findAllByOrderByScopeCdAsc();

    List<QuringMcpServerScope> findAllByServerNameOrderByScopeCdAsc(String serverName);

    @Modifying
    @Query("DELETE FROM QuringMcpServerScope s WHERE s.serverName = :name")
    int deleteByServerName(@Param("name") String name);
}
