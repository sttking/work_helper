package com.daquv.quvi.dto.eval;

import java.time.LocalDateTime;

import com.daquv.quvi.entity.EvalRunStatus;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 한 Eval Case 가 한 run 에서 받은 판정. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalCaseHistoryEntryDto {
    private Long runId;
    private LocalDateTime runStartedAt;
    private EvalRunStatus runStatus;
    private Long versionId;
    private String branchName;
    private Integer versionNumber;
    private Long resultId;
    private String workflowId;
    private EvalRunCaseComparisonDto.Bucket bucket;
    private Boolean overallPassed;
    private Verdict resultVerdict;
    private String verdictDetail;
    private Boolean timePassed;
    private Boolean trajectoryPassed;
}
