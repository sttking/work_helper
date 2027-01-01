package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Node;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface NodeRepository extends JpaRepository<Node, String> {

    @Query("SELECT n FROM Node n LEFT JOIN FETCH n.generations WHERE n.workflow.workflowId = :workflowId ORDER BY n.nodeStart")
    List<Node> findByWorkflowIdWithGenerations(@Param("workflowId") String workflowId);

    /** 해체 요약의 "남는 수" — 든 Workflow 의 행에 적힌 Universe 로 센다({@link WorkflowRepository#countByUniverseId} 와 같은 자). */
    @Query("SELECT COUNT(n) FROM Node n WHERE n.workflow.universeId = :universeId")
    long countByWorkflowUniverseId(@Param("universeId") Long universeId);

    @Query("SELECT n.nodeId FROM Node n WHERE n.workflow.workflowId = :workflowId")
    List<String> findIdsByWorkflowId(@Param("workflowId") String workflowId);

    /** Workflow 의 단계 — 행은 {@code [nodeName, nodeStatus, nodeStart, nodeEnd]}, 시작순. generation 을 싣지 않는 가벼운 판. */
    @Query("SELECT n.nodeName, n.nodeStatus, n.nodeStart, n.nodeEnd FROM Node n "
         + "WHERE n.workflow.workflowId = :workflowId ORDER BY n.nodeStart")
    List<Object[]> findStepsByWorkflowId(@Param("workflowId") String workflowId);

    @Query("SELECT n FROM Node n JOIN n.generations g WHERE g.id = :generationId")
    Optional<Node> findByGenerationId(@Param("generationId") String generationId);

    /**
     * Workflow 의 특정 상태 node 를 최신순 (이름 무관) — 중단된 turn 의 마지막 완료 지점 탐색용.
     * nodeStart 동률(같은 밀리초에 끝난 병렬 node) 시 nodeEnd 로 tie-break.
     */
    @Query("SELECT n FROM Node n WHERE n.workflow.workflowId = :workflowId " +
           "AND n.nodeStatus = :status ORDER BY n.nodeStart DESC, n.nodeEnd DESC")
    List<Node> findByWorkflowIdAndNodeStatusOrderByNodeStartDesc(
            @Param("workflowId") String workflowId, @Param("status") Node.NodeStatus status);

    @Transactional
    @Modifying
    @Query("DELETE FROM Node n WHERE n.workflow.workflowId = :workflowId")
    int deleteByWorkflowId(@Param("workflowId") String workflowId);
}