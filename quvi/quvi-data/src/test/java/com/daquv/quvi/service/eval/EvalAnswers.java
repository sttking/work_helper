package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.repository.EvalRunResultRepository;

/**
 * 시험이 케이스 하나의 결과 행을 운영 길의 저장 도구로 만든다 — 맡은 행(claimAnswer 가 넣는 pending 행)을 updateResultById 가
 * 채운다. 맡기의 잠금·run 상태 검사는 맡는 시험이 따로 잠그므로 여기서는 행을 직접 넣어, 시험 트랜잭션 안에서 만든 run 에도 쓴다.
 */
final class EvalAnswers {

    private EvalAnswers() {
    }

    static EvalRunResult answer(EvalRunService service, EvalRunResultRepository results, Long runId,
                                Integer evalCaseId, String inputQuestion, EvalComparisonResult r) {
        EvalRunResult claimed = results.save(EvalRunResult.builder().runId(runId).evalCaseId(evalCaseId).build());
        service.updateResultById(claimed.getId(), inputQuestion, r);
        return results.findById(claimed.getId()).orElseThrow();
    }
}
