package com.daquv.quviagent.mcpregistry;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringMcpServerRepository extends Repository<QuringMcpServer, String> {

    QuringMcpServer saveAndFlush(QuringMcpServer server);

    Optional<QuringMcpServer> findById(String name);

    List<QuringMcpServer> findAllByOrderByNameAsc();

    @Modifying(clearAutomatically = true)
    @Query("UPDATE QuringMcpServer s SET s.asksBeforeWrites = :asks WHERE s.name = :name")
    int updateAsksBeforeWrites(@Param("name") String name, @Param("asks") int asks);

    @Modifying
    @Query("DELETE FROM QuringMcpServer s WHERE s.name = :name")
    int deleteByName(@Param("name") String name);
}
