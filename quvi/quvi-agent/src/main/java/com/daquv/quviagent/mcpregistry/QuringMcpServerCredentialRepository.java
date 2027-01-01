package com.daquv.quviagent.mcpregistry;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface QuringMcpServerCredentialRepository extends JpaRepository<QuringMcpServerCredential, QuringMcpServerCredential.Key> {

    Optional<QuringMcpServerCredential> findByServerNameAndUserId(String serverName, String userId);

    List<QuringMcpServerCredential> findByUserIdOrderByServerNameAsc(String userId);

    void deleteByServerName(String serverName);

    int deleteByServerNameAndUserId(String serverName, String userId);

    void deleteByUserId(String userId);
}
