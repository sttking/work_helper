package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * turn 의 문장 하나에 재작성 제안이 섰다는 표시 — 문장마다 한 행이고, 기본키 충돌이 동시에 낸 제안 중 먼저 든 하나를 고른다.
 * 제안 본문은 text_store 에 있다. turn 을 지우는 쪽이 함께 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_rewrite_proposal_claim")
@IdClass(RewriteProposalClaimId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class RewriteProposalClaim {

    @Id
    @Column(name = "workflow_id", length = 255, nullable = false)
    private String workflowId;

    @Id
    @Column(name = "stmt_index", nullable = false)
    private Integer stmtIndex;
}
