package com.daquv.quvi.repository;

import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.entity.PipelineObject;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface PipelineObjectRepository extends JpaRepository<PipelineObject, Long> {

    List<PipelineObject> findAllByOrderByDbSourceIdAscSchemaNameAscObjectNameAsc();

    List<PipelineObject> findByDbSourceIdAndKind(Long dbSourceId, PipelineObjectKind kind);

    List<PipelineObject> findByPipelineId(Long pipelineId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE PipelineObject o SET o.pipelineId = NULL WHERE o.pipelineId = :pipelineId")
    int detach(@Param("pipelineId") Long pipelineId);
}
