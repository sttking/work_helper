package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PipelineCursor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface PipelineCursorRepository extends JpaRepository<PipelineCursor, Long> {

    Optional<PipelineCursor> findByPipelineIdAndStreamTable(Long pipelineId, String streamTable);

    List<PipelineCursor> findByPipelineId(Long pipelineId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM PipelineCursor c WHERE c.pipelineId = :pipelineId")
    int deleteByPipelineId(@Param("pipelineId") Long pipelineId);
}
