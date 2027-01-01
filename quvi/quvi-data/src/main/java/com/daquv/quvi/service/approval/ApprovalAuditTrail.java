package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.service.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * 승인 틀의 Audit Log 줄 — 신청·결정·바깥으로 보냄·바깥 결정을 받음·Permit 을 쓴 일 하나가 한 줄이고, 거절도 한 줄이다. 줄은 요청의 transaction
 * 이 되돌아가도 남는다({@link AuditLogService}). 요청 안에서 줄을 남기면 그 요청을 공통 입구에서 넘겨받는다 — 입구가 같은 조작을 한 줄
 * 더 남기지 않는다.
 */
@Component
@RequiredArgsConstructor
class ApprovalAuditTrail {

    static final String REQUEST = "approval.request";
    static final String APPROVE = "approval.approve";
    static final String REJECT = "approval.reject";
    static final String CANCEL = "approval.cancel";
    static final String REVOKE = "approval.revoke";
    static final String RECEIVE = "approval.receive";
    static final String FORWARD = "approval.forward";
    static final String PERMIT_USE = "approval.permit-use";

    /** 서명이 서기 전의 바깥 요청 줄의 행위자 — 이름을 믿을 수 있는 것은 서명이 맞은 뒤의 결정자뿐이다. */
    static final String ACTOR_EXTERNAL = "external-approval";

    private final AuditLogService auditLogService;

    void done(String actor, String action, String target, String summary) {
        auditLogService.recordAs(actor, action, target, true, null, summary);
        handOver();
    }

    void refused(String actor, String action, String target, ApprovalRefusal refusal, String summary) {
        auditLogService.recordAs(actor, action, target, false, refusal.name(), summary);
        handOver();
    }

    /** 거절이 아니라 일이 실패한 줄 — 바깥으로 보내지 못한 것처럼. */
    void failed(String actor, String action, String target, String reason, String summary) {
        auditLogService.recordAs(actor, action, target, false, reason, summary);
        handOver();
    }

    // 넘김은 줄을 남긴 바로 그 자리에서 한다 — controller 가 service 부르기 전에 넘기면 service 가 줄 없이 던진 거절(긴 사유·메모)이
    // 어디에도 없게 되고, 성공한 뒤에만 넘기면 거절이 두 줄이 된다. 입구는 넘김을 자기 목록의 경로에서만 읽으므로, 다른 요청 안에서
    // 남는 줄(Permit 을 쓴 일)이 그 요청의 입구 줄을 지우지 않는다.
    private static void handOver() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            request.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE, RequestAttributes.SCOPE_REQUEST);
        }
    }

    static String requestTarget(Long requestId) {
        return "approval-request:" + requestId;
    }
}
