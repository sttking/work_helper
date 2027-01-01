package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Generation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface GenerationRepository extends JpaRepository<Generation, String> {

    @Query("SELECT g.id FROM Generation g WHERE g.node.nodeId IN " +
           "(SELECT n.nodeId FROM Node n WHERE n.workflow.workflowId = :workflowId)")
    List<String> findIdsByWorkflowId(@Param("workflowId") String workflowId);

    @Query("SELECT DISTINCT g.model FROM Generation g WHERE g.model IS NOT NULL AND g.node.nodeId IN " +
           "(SELECT n.nodeId FROM Node n WHERE n.workflow.workflowId = :workflowId)")
    List<String> findModelsByWorkflowId(@Param("workflowId") String workflowId);

    @Transactional
    @Modifying
    @Query("DELETE FROM Generation g WHERE g.node.nodeId IN " +
           "(SELECT n.nodeId FROM Node n WHERE n.workflow.workflowId = :workflowId)")
    int deleteByWorkflowId(@Param("workflowId") String workflowId);

    /** 비어 있는 칸만 채운다 — 옛 기록을 옮기는 이관이 새 기록을 덮지 않게 한다. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Generation g SET g.toolChoice = :toolChoice WHERE g.id = :id AND g.toolChoice IS NULL")
    int fillToolChoice(@Param("id") String id, @Param("toolChoice") String toolChoice);
}
