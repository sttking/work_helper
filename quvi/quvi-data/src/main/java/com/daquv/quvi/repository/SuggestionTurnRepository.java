package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SuggestionTurn;
import com.daquv.quvi.entity.SuggestionTurnId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface SuggestionTurnRepository extends Repository<SuggestionTurn, SuggestionTurnId> {

    @Query("SELECT t.workflowId FROM SuggestionTurn t WHERE t.universeId = :universeId")
    List<String> workflowIdsOf(@Param("universeId") Long universeId);

    boolean existsByUniverseIdAndWorkflowId(Long universeId, String workflowId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO SuggestionTurn (universeId, workflowId) VALUES (:universeId, :workflowId)")
    int insert(@Param("universeId") Long universeId, @Param("workflowId") String workflowId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM SuggestionTurn t WHERE t.universeId = :universeId")
    int deleteUniverse(@Param("universeId") Long universeId);
}
