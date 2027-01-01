package com.daquv.quvi.repository;

import com.daquv.quvi.dto.eval.Verdict;

/**
 * 한 run 에서 통과하지 못한 케이스의 (runId, evalCaseId, 판정) projection.
 *
 * <p><b>번호와 판정만</b> 뽑는 것이 요점이다 — run 이력 목록은 케이스 텍스트에 비례해 커지면 안 되고,
 * 질문·사유·추적 핸들은 케이스별 상태 조회가 이미 부분집합으로 준다. 판정이 실리는 이유는 실패 번호
 * 목록에 Undecidable·Grain·Range를 섞으면 차집합이 거짓 회귀를 만들기 때문이다.
 */
public interface RunFailedTest {
    Long getRunId();

    Integer getEvalCaseId();

    /** 판정 넷 이전 run 은 null — FAIL 로 본다. */
    Verdict getResultVerdict();
}
