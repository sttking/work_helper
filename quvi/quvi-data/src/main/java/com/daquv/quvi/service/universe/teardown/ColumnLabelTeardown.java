package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.repository.ColumnLabelCandidateRepository;
import com.daquv.quvi.repository.ColumnLabelEvidenceRepository;
import com.daquv.quvi.repository.ColumnLabelHistoryRepository;
import com.daquv.quvi.repository.ColumnLabelRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** Column Label 과 그 후보·증거·이력. */
@Component
@RequiredArgsConstructor
public class ColumnLabelTeardown implements UniverseTeardownStep {

    private final ColumnLabelRepository columnLabelRepository;
    private final ColumnLabelCandidateRepository columnLabelCandidateRepository;
    private final ColumnLabelEvidenceRepository columnLabelEvidenceRepository;
    private final ColumnLabelHistoryRepository columnLabelHistoryRepository;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.columnLabels(columnLabelRepository.findByUniverseId(universeId).size())
                .columnLabelCandidates(columnLabelCandidateRepository.countByUniverseId(universeId))
                .columnLabelEvidence(columnLabelEvidenceRepository.countByCandidateUniverseId(universeId))
                .columnLabelHistory(columnLabelHistoryRepository.countByUniverseId(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(() -> {
            columnLabelRepository.deleteAll(columnLabelRepository.findByUniverseId(universeId));
            // 증거는 후보를 app 참조로만 가리킨다(FK 없음) — 후보보다 먼저 지워야 주인 잃은 행이 남지 않는다.
            columnLabelEvidenceRepository.deleteByCandidateUniverseId(universeId);
            columnLabelCandidateRepository.deleteAll(columnLabelCandidateRepository.findByUniverseId(universeId));
            columnLabelHistoryRepository.deleteAll(columnLabelHistoryRepository.findByUniverseId(universeId));
        });
    }
}
