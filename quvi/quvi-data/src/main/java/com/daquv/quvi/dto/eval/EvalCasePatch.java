package com.daquv.quvi.dto.eval;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Eval Case 의 부분 변경 — null 인 칸은 그대로 둔다. 배열 칸(대체 Gold·후속 turn·도구 상한)은 통째로 바뀌고 빈 배열은
 * 비운다. 사람이 누른 Suggestion 카드의 [Apply] 가 쓴다 — agent 는 제안만 한다.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalCasePatch {
    private String question;
    private String goldSql;
    private List<AltGoldSql> altGoldSqls;
    private List<FollowUpTurn> followUpTurns;
    // 결과 비교 설정 칸은 EvalComparisonPatch 한 곳에만 둔다. @JsonUnwrapped 가 본문을 평평하게 잇는다 — 빼면 [Apply] 가 보낸
    // 비교 설정 칸이 말없이 버려진다. builder 로 만든 patch 는 null 일 수 있다(비교 설정은 그대로).
    @JsonUnwrapped
    private EvalComparisonPatch comparison;
    private String description;
    private Long maxNl2sqlTimeMs;
    private Long maxSqlExecTimeMs;
    private Integer maxTotalToolCalls;
    private List<EvalCaseRequest.ToolLimit> toolLimits;
    /** Pass 단계 — 빈 문자열은 지운다. */
    private String passLevel;
    /** Eval 의 쪽 — 빈 문자열은 자동으로 되돌린다. */
    private String evalSplit;
    /**
     * 「전역 채점 설정 따름」(NULL)으로 되돌릴 칸 이름 — {@code EvalCrudService.GLOBAL_SCORING_FIELDS} 가운데서. null 인 칸이 "그대로" 라
     * 위의 칸으로는 NULL 을 적을 수 없다. 같은 칸에 값도 오면 거절된다.
     */
    private List<String> resetToGlobal;
}
