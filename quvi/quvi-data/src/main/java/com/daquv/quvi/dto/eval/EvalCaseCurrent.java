package com.daquv.quvi.dto.eval;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Suggestion 카드가 [Apply] 직전에 다시 읽는 Eval Case 의 지금 값 — 카드가 바꾸자고 할 수 있는 칸 전부. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EvalCaseCurrent {
    private String goldSql;
    private EvalComparisonSettings comparison;
    private List<AltGoldSql> altGoldSqls;
    private List<FollowUpTurn> followUpTurns;
    private String description;
    private Long maxNl2sqlTimeMs;
    private Long maxSqlExecTimeMs;
    private Integer maxTotalToolCalls;
    private List<EvalCaseRequest.ToolLimit> toolLimits;
    private String passLevel;
    /** 사람이 정한 Eval 의 쪽({@code train}·{@code heldOut}). null 은 자동. */
    private String evalSplit;
}
