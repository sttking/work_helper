package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.daquv.quvi.entity.DecisionHead;
import com.daquv.quvi.entity.NodeType;

public interface DecisionHeadRepository extends JpaRepository<DecisionHead, Long> {

    List<DecisionHead> findByUniverseIdAndNodeTypeOrderByIdDesc(Long universeId, NodeType nodeType);

    Optional<DecisionHead> findByIdAndUniverseId(Long id, Long universeId);

    Optional<DecisionHead> findFirstByTrainingRunId(Long trainingRunId);

    List<DecisionHead> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);
}
