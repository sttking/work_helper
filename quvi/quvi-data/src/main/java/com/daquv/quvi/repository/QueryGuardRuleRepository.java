package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import com.daquv.quvi.entity.QueryGuardRule;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QueryGuardRuleRepository extends JpaRepository<QueryGuardRule, Long> {

    List<QueryGuardRule> findByDbConnectionIdOrderByIdAsc(Long dbConnectionId);

    Optional<QueryGuardRule> findByDbConnectionIdAndName(Long dbConnectionId, String name);
}
