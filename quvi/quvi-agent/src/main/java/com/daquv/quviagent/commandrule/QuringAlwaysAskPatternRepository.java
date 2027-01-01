package com.daquv.quviagent.commandrule;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface QuringAlwaysAskPatternRepository extends JpaRepository<QuringAlwaysAskPattern, QuringAlwaysAskPattern.Key> {

    List<QuringAlwaysAskPattern> findByHostKindAndHostNameOrderByAddedAtAscPatternAsc(String hostKind, String hostName);
}
