package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.NodeType;

public interface DecisionExampleRepository extends JpaRepository<DecisionExample, Long> {

    List<DecisionExample> findByUniverseIdAndNodeTypeOrderByIdDesc(Long universeId, NodeType nodeType);

    Optional<DecisionExample> findByIdAndUniverseId(Long id, Long universeId);

    List<DecisionExample> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE DecisionExample e SET e.answer = :to WHERE e.nodeType = :nodeType AND e.answer IN :from")
    int replaceAnswers(@Param("nodeType") NodeType nodeType, @Param("from") Collection<String> from,
                       @Param("to") String to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE DecisionExample e SET e.referenceAnswer = :to"
         + " WHERE e.nodeType = :nodeType AND e.referenceAnswer IN :from")
    int replaceReferenceAnswers(@Param("nodeType") NodeType nodeType, @Param("from") Collection<String> from,
                                @Param("to") String to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE DecisionExample e SET e.servedPick = :to WHERE e.nodeType = :nodeType AND e.servedPick IN :from")
    int replaceServedPicks(@Param("nodeType") NodeType nodeType, @Param("from") Collection<String> from,
                           @Param("to") String to);

    /**
     * 그 Universe 에서 판정 입력을 남긴 turn — 최근 것부터. 행은 {@code [workflowId, workflowStart]}.
     * 판정 입력은 turn 의 WORKFLOW text_store 칸이라 그 칸이 있는 turn 만 고른다.
     */
    @Query("select w.workflowId, w.workflowStart from Workflow w, TextStore t"
            + " where t.entityType = :entityType and t.entityId = w.workflowId and t.fieldName = :fieldName"
            + " and t.seq = 0 and w.universeId = :universeId order by w.workflowStart desc")
    List<Object[]> findTurnsWithField(@Param("universeId") Long universeId, @Param("entityType") String entityType,
                                      @Param("fieldName") String fieldName, Pageable page);

    /** 계약: {@code workflowIds} 는 호출자가 1000 개 이하로 나눠 준다. 행은 [workflowId, workflowStart]. */
    @Query("select w.workflowId, w.workflowStart from Workflow w where w.universeId = :universeId"
            + " and w.workflowId in :workflowIds")
    List<Object[]> findWorkflowStartsInUniverse(@Param("universeId") Long universeId,
                                                @Param("workflowIds") Collection<String> workflowIds);
}
