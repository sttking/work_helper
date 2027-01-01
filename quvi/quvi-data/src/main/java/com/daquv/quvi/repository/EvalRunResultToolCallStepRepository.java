package com.daquv.quvi.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.EvalRunResultToolCallStep;

public interface EvalRunResultToolCallStepRepository
        extends JpaRepository<EvalRunResultToolCallStep, EvalRunResultToolCallStep.PK> {

    List<EvalRunResultToolCallStep> findByResultIdOrderByTurnIndexAscSeqAsc(Long resultId);

    List<EvalRunResultToolCallStep> findByResultIdInOrderByTurnIndexAscSeqAsc(List<Long> resultIds);

    void deleteByResultId(Long resultId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM EvalRunResultToolCallStep s WHERE s.resultId IN :resultIds")
    int deleteByResultIdIn(@Param("resultIds") List<Long> resultIds);
}
