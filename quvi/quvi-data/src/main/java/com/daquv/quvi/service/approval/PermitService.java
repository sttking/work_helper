package com.daquv.quvi.service.approval;

import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.repository.ApprovalRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Permit 를 쓰는 자리가 묻는 곳. 판정은 쓰는 그때 저장소와 시계에서 읽는다 — Permit 을 파일·링크·세션에 옮겨 들지 않는다. 끝이 지났거나 거둔
 * 것은 다음 읽기부터 없다.
 *
 * <p>계약: 이것은 "그 사람이 그 결과에 Permit 를 쥐었는가" 만 답한다. 그 사람 본인이 읽는 자리인지(에이전트·예약된 실행·MCP·알림·남을 대신한
 * 읽기가 아닌지)는 부르는 쪽이 가린다.
 */
@Service
public class PermitService {

    private final ApprovalRequestRepository requestRepository;
    private final ApprovalAuditTrail audit;
    private final Clock clock;

    @Autowired
    public PermitService(ApprovalRequestRepository requestRepository, ApprovalAuditTrail audit) {
        this(requestRepository, audit, Clock.systemDefaultZone());
    }

    PermitService(ApprovalRequestRepository requestRepository, ApprovalAuditTrail audit, Clock clock) {
        this.requestRepository = requestRepository;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public boolean holdsMaskingRelease(String userId, String workflowId, int itemIndex) {
        return maskingReleasePermit(userId, workflowId, itemIndex).isPresent();
    }

    /** 그 사람이 그 결과에 지금 쥔 Permit 의 신청 id — 그것으로 행을 내보냈으면 이 id 를 {@link #recordUse} 에 넘긴다. */
    @Transactional(readOnly = true)
    public Optional<Long> maskingReleasePermit(String userId, String workflowId, int itemIndex) {
        return livePermit(userId, workflowId, itemIndex).map(ApprovalRequest::getApprovalRequestId);
    }

    /**
     * Permit 를 쓴 일을 Audit Log 에 한 줄 남긴다. 계약: {@code permitId} 는 그 쓰임을 판정한 {@link #maskingReleasePermit} 가
     * 준 것이다.
     */
    public void recordUse(long permitId, String userId, String workflowId, int itemIndex, String channel) {
        // 다시 판정하지 않는다 — 판정 뒤 행을 읽는 사이(창 밖 다시 읽기는 오래 걸린다)에 끝이 지나거나 거두어져도 행은 이미
        // 그 Permit 로 나갔다. 여기서 다시 물으면 그 쓰임이 줄 없이 남는다.
        audit.done(userId, ApprovalAuditTrail.PERMIT_USE, ApprovalAuditTrail.requestTarget(permitId),
                "action=" + ApprovalAction.MASKING_RELEASE + " workflow=" + workflowId + " item=" + itemIndex
                        + " channel=" + channel);
    }

    private Optional<ApprovalRequest> livePermit(String userId, String workflowId, int itemIndex) {
        if (userId == null || workflowId == null) {
            return Optional.empty();
        }
        List<ApprovalRequest> permits = requestRepository.findLivePermits(userId, workflowId, itemIndex,
                ApprovalAction.MASKING_RELEASE, ApprovalState.APPROVED, LocalDateTime.now(clock));
        return permits.stream().findFirst();
    }
}
