package com.daquv.quvi.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.EvalRunResultToolCall;

public interface EvalRunResultToolCallRepository
        extends JpaRepository<EvalRunResultToolCall, EvalRunResultToolCall.PK> {

    List<EvalRunResultToolCall> findByResultIdIn(List<Long> resultIds);

    void deleteByResultId(Long resultId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM EvalRunResultToolCall c WHERE c.resultId IN :resultIds")
    int deleteByResultIdIn(@Param("resultIds") List<Long> resultIds);
}
