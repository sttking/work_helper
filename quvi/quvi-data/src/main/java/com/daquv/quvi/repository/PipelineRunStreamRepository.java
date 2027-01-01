package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PipelineRunStream;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

public interface PipelineRunStreamRepository extends JpaRepository<PipelineRunStream, Long> {

    List<PipelineRunStream> findByPipelineRunIdOrderByPipelineRunStreamIdAsc(Long pipelineRunId);

    List<PipelineRunStream> findByPipelineRunIdIn(Collection<Long> pipelineRunIds);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM PipelineRunStream s WHERE s.pipelineRunId = :runId")
    int deleteByPipelineRunId(@Param("runId") Long runId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM PipelineRunStream s WHERE s.pipelineId = :pipelineId")
    int deleteByPipelineId(@Param("pipelineId") Long pipelineId);
}
