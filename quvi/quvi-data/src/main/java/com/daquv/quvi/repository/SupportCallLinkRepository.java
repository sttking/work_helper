package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.SupportCallLink;

public interface SupportCallLinkRepository extends Repository<SupportCallLink, String> {

    Optional<SupportCallLink> findByCallWorkflowId(String callWorkflowId);

    List<SupportCallLink> findBySubjectWorkflowId(String subjectWorkflowId);

    /** 이미 있으면 기본키 충돌로 실패한다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO SupportCallLink (callWorkflowId, subjectWorkflowId, relation)"
            + " VALUES (:callWorkflowId, :subjectWorkflowId, :relation)")
    int insert(@Param("callWorkflowId") String callWorkflowId,
               @Param("subjectWorkflowId") String subjectWorkflowId, @Param("relation") String relation);

    /** 그 turn 이 호출인 행과 대상인 행을 함께. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM SupportCallLink l WHERE l.callWorkflowId = :workflowId OR l.subjectWorkflowId = :workflowId")
    int deleteByWorkflowId(@Param("workflowId") String workflowId);
}
