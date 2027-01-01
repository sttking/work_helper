package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PipelineQuarantine;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface PipelineQuarantineRepository extends JpaRepository<PipelineQuarantine, Long> {

    List<PipelineQuarantine> findByPipelineRunIdOrderByPipelineQuarantineIdAsc(Long pipelineRunId, Pageable page);

    List<PipelineQuarantine> findByPipelineRunIdAndStreamTableOrderByPipelineQuarantineIdAsc(Long pipelineRunId,
                                                                                          String streamTable,
                                                                                          Pageable page);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM PipelineQuarantine q WHERE q.pipelineRunId = :runId")
    int deleteByPipelineRunId(@Param("runId") Long runId);
}
