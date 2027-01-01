package com.daquv.quvi.service.approval;

import com.daquv.quvi.entity.ApprovalRequest;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 바깥 승인 주소를 설정하지 않은 배포의 문 — 아무것도 보내지 않고 아무것도 승인하지 않는다. */
@Component
@Conditional(ExternalEndpointConfigured.Absent.class)
public class DisabledExternalApprovalGateway implements ExternalApprovalGateway {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
        return Optional.empty();
    }

    @Override
    public ExternalDecision poll(ApprovalRequest request) {
        return ExternalDecision.none();
    }
}
