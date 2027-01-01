package com.daquv.quvi.service.approval;

import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 질문한 사람의 지금 Universe 에서 답한 turn 의 행이 남은 항목 가운데, 그 사람의 표가 Hide from everyone 말고도 가리는 컬럼이 있는 것만 가리킬
 * 수 있다. 남의 turn 과 없는 turn 은 같은 거절이다 — 갈라 주면 workflowId 가 있는지 드러난다.
 *
 * <p>계약: 부르는 쪽 thread 의 신원이 {@code userId} 다 — 가림 여부는 그 사람의 역할 판정({@link MaskingViewer})으로 본다.
 */
@Service
@RequiredArgsConstructor
public class DefaultReleaseTargets implements ReleaseTargets {

    private final Nl2sqlResultStorageService results;

    @Override
    public Optional<ApprovalRefusal> refusal(String userId, String workflowId, int itemIndex) {
        if (workflowId == null || workflowId.isBlank() || !results.isOwnedBy(workflowId, userId)) {
            return Optional.of(ApprovalRefusal.NOT_ASKER);
        }
        if (!results.answeredInUniverseOf(workflowId, userId)
                || results.readItemIndexEntry(workflowId, itemIndex).filter(e -> e.rowCount() != null).isEmpty()) {
            return Optional.of(ApprovalRefusal.NO_SUCH_RESULT);
        }
        // Permit 는 Hide from everyone 을 풀지 못한다 — 표 page 가 그 사람에게 더 가리는 것이 없으면 풀 것이 없다.
        if (!results.masksBeyondRecord(workflowId, itemIndex, MaskingViewer.currentIsOperator())) {
            return Optional.of(ApprovalRefusal.NOTHING_MASKED);
        }
        return Optional.empty();
    }
}
