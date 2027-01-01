package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.AnalysisEvidenceTag;

public interface AnalysisEvidenceTagRepository extends JpaRepository<AnalysisEvidenceTag, AnalysisEvidenceTag.PK> {

    @Query("SELECT t.tag FROM AnalysisEvidenceTag t WHERE t.workflowId = :workflowId")
    List<String> findTags(@Param("workflowId") String workflowId);

    @Query("SELECT DISTINCT t.workflowId FROM AnalysisEvidenceTag t WHERE t.workflowId IN :workflowIds")
    List<String> findTaggedWorkflowIds(@Param("workflowIds") Collection<String> workflowIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM AnalysisEvidenceTag t WHERE t.workflowId = :workflowId")
    int deleteByWorkflowId(@Param("workflowId") String workflowId);
}
