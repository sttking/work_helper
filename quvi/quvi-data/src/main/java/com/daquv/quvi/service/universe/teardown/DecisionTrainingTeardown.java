package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionTrainingRun;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.DecisionHeadParamRepository;
import com.daquv.quvi.repository.DecisionHeadRepository;
import com.daquv.quvi.repository.DecisionTrainingRunRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Training Example · Training Run · Decision Head 와 그 text_store 칸, run 의 가중치 행, Eval Case 가져오기가 남긴 Gold 사용 판단. 모두 Universe 의 행이라 Version 삭제 사슬과
 * 무관하다.
 */
@Component
@RequiredArgsConstructor
public class DecisionTrainingTeardown implements UniverseTeardownStep {

    private final DecisionExampleRepository exampleRepository;
    private final DecisionTrainingRunRepository runRepository;
    private final DecisionHeadRepository headRepository;
    private final DecisionHeadParamRepository paramRepository;
    private final TextStoreService textStoreService;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.decisionExamples(exampleRepository.countByUniverseId(universeId))
                .decisionTrainingRuns(runRepository.countByUniverseId(universeId))
                .decisionHeads(headRepository.countByUniverseId(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(() -> {
            List<DecisionExample> examples = exampleRepository.findByUniverseId(universeId);
            textStoreService.deleteByEntityIds(TextStoreEntityType.DECISION_EXAMPLE,
                    examples.stream().map(e -> String.valueOf(e.getId())).toList());
            exampleRepository.deleteAll(examples);
            textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.EXPR_GOLD_USE, universeId + ":");
        }, () -> {
            headRepository.deleteAll(headRepository.findByUniverseId(universeId));
            List<DecisionTrainingRun> runs = runRepository.findByUniverseId(universeId);
            List<Long> runIds = runs.stream().map(DecisionTrainingRun::getId).toList();
            InListChunks.split(runIds).forEach(paramRepository::deleteByTrainingRunIds);
            textStoreService.deleteByEntityIds(TextStoreEntityType.DECISION_RUN,
                    runIds.stream().map(String::valueOf).toList());
            runRepository.deleteAll(runs);
        });
    }
}
