package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.EvalRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Eval Case 와 그 run. run 을 먼저, 케이스를 나중에 — 반대로 하면 케이스 삭제가 결과 행의 {@code eval_case_id} 를 비우는
 * 일을 하는데, 그 결과 행은 곧 통째로 지워질 것이라 그 작업이 통째로 헛돈다.
 */
@Component
@RequiredArgsConstructor
public class EvalTeardown implements UniverseTeardownStep {

    private final EvalRunService evalRunService;
    private final EvalCrudService evalCrudService;
    private final EvalCaseRepository evalCaseRepository;
    private final EvalRunRepository evalRunRepository;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.evalCases(evalCaseRepository.countByUniverseId(universeId))
                .evalRuns(evalRunRepository.findByUniverseId(universeId).size());
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(
                () -> evalRunService.deleteRunsByUniverseId(universeId),
                () -> evalCrudService.deleteEvalCasesInUniverse(universeId));
    }
}
