package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link RewriteProposalClaim} 복합 PK (workflow_id, stmt_index). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RewriteProposalClaimId implements Serializable {
    private String workflowId;
    private Integer stmtIndex;
}
