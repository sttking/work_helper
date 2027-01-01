package com.daquv.quvi.repository;

import com.daquv.quvi.dto.eval.Verdict;

/**
 * 한 run 결과 행의 짝 키와 판정만 뽑은 projection — run 이력 목록의 나빠짐·좋아짐 수는 이것으로 센다. 결과 행 전체와
 * Eval Case 행을 읽으면 목록 한 page 가 케이스 수와 사유 텍스트에 비례해 커진다.
 */
public interface RunCaseVerdict {
    Long getRunId();

    Long getId();

    Integer getEvalCaseId();

    String getCaseKey();

    Boolean getOverallPassed();

    Verdict getResultVerdict();

    Boolean getTimePassed();

    Boolean getTrajectoryPassed();
}
