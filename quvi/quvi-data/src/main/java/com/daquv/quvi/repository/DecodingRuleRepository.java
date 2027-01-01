package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.NodeType;

public interface DecodingRuleRepository extends JpaRepository<DecodingRule, Long> {

    List<DecodingRule> findByVersionIdOrderByIdAsc(Long versionId);

    List<DecodingRule> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);

    Optional<DecodingRule> findByVersionIdAndNodeTypeAndKindAndSiteAndTargetKey(
            Long versionId, NodeType nodeType, DecodingRuleKind kind, DecodingSite site, String targetKey);
}
