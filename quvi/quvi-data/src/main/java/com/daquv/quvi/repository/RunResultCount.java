package com.daquv.quvi.repository;

/**
 * 한 run 의 실제 persist 된 결과 행(quvi_eval_run_result) 기준 pass/fail 집계 projection.
 *
 * <p>display 카운트(eval_run.pass_count/fail_count)는 실행 시점 in-memory 집계라서, 결과 행
 * persist 가 실패하면 "카운트는 있는데 결과 행은 없는" 모순이 남는다.
 * 조회 시 이 projection 으로 카운트를 실제 행에서 재계산해 list/summary 가 detail(results)과
 * 항상 일치하게 한다.
 */
public interface RunResultCount {
    Long getRunId();

    Long getPassCount();

    Long getFailCount();

    /** fail 의 부분집합 — Grain·Range·Undecidable는 overall false 이지만 실패 칸에 세지 않는다. */
    Long getGrainMismatchCount();

    Long getRangeWiderCount();

    Long getUndecidableCount();
}
