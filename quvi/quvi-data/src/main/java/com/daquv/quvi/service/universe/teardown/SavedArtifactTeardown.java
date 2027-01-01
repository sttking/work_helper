package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.report.ReportCrudService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Report 와 Saved SQL. Report 를 Saved SQL 보다 먼저 — Report 삭제가 자기가 소유한 chip Saved SQL 을 함께 정리하므로, 순서를
 * 뒤집으면 Report 가 이미 없는 Saved SQL 을 지우려 든다(무해하지만 그 GC 가 무의미해진다).
 */
@Component
@RequiredArgsConstructor
public class SavedArtifactTeardown implements UniverseTeardownStep {

    private final ReportCrudService reportCrudService;
    private final SavedSqlBindingService savedSqlBindingService;
    private final SavedSqlRepository savedSqlRepository;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.bookmarks(savedSqlRepository.findByUniverseId(universeId).size())
                .reports(reportCrudService.countInUniverse(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(
                () -> reportCrudService.deleteReportsInUniverse(universeId),
                () -> savedSqlRepository.findByUniverseId(universeId)
                        .forEach(b -> savedSqlBindingService.deleteInUniverseTeardown(b.getBookmarkId())));
    }
}
