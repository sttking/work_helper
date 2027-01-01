package com.daquv.quvi.service.issue;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.branch.MainVersionCommitted;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * merge 로 새 main 이 생기면 그 Branch 를 가리키던 열린 Issue 를 닫는다. 새 main 의 sourceVersionId 가 merge 된 Branch 다 —
 * revert 는 이 이벤트를 내지 않으므로 되돌리기가 Issue 를 닫는 일은 없다.
 *
 * <p>실패해도 삼킨다 — merge 는 이미 커밋됐고, Issue 가 열린 채 남는 것과 merge 가 실패한 것은 다른 사건이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IssueMergeTrigger {

    private final LayerVersionRepository versionRepository;
    private final IssueService issueService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMainVersionCommitted(MainVersionCommitted event) {
        if (event.newMainVersionId() == null) return;
        try {
            Long branchId = versionRepository.findById(event.newMainVersionId())
                    .map(LayerVersion::getSourceVersionId).orElse(null);
            if (branchId == null) return;
            String mergedBy = versionRepository.findById(branchId).map(LayerVersion::getMergedBy).orElse(null);
            int closed = issueService.closeMerged(branchId, mergedBy);
            if (closed > 0) {
                log.info("[Issue] merge 로 닫음 branch={} count={}", branchId, closed);
            }
        } catch (Exception e) {
            log.warn("[Issue] merge 후 Issue 닫기 실패 mainVersionId={} reason={}",
                    event.newMainVersionId(), e.getMessage(), e);
        }
    }
}
