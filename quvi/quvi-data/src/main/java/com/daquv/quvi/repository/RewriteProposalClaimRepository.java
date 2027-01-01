package com.daquv.quvi.repository;

import com.daquv.quvi.entity.RewriteProposalClaim;
import com.daquv.quvi.entity.RewriteProposalClaimId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface RewriteProposalClaimRepository extends Repository<RewriteProposalClaim, RewriteProposalClaimId> {

    /**
     * 이미 있으면 기본키 충돌로 실패한다. 호출 트랜잭션에서 낸다 — 제안 본문과 함께 커밋돼야 진 쪽이 표시를 볼 때 본문도 본다.
     * 충돌하면 PostgreSQL 은 그 트랜잭션 전체를 무르므로, 호출자는 이 일만 하는 트랜잭션을 연다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO RewriteProposalClaim (workflowId, stmtIndex) VALUES (:workflowId, :stmtIndex)")
    int insert(@Param("workflowId") String workflowId, @Param("stmtIndex") Integer stmtIndex);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM RewriteProposalClaim c WHERE c.workflowId = :workflowId")
    int deleteByWorkflowId(@Param("workflowId") String workflowId);
}
