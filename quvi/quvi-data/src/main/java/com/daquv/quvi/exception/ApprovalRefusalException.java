package com.daquv.quvi.exception;

import lombok.Getter;

/** 승인 틀의 거절 — 상태 코드는 {@link ApprovalRefusal} 이 정하고 이름은 응답 본문의 code 로 간다. */
@Getter
public class ApprovalRefusalException extends BusinessException {

    private final ApprovalRefusal refusal;

    public ApprovalRefusalException(ApprovalRefusal refusal) {
        super(refusal.getHttpStatus(), refusal.getMessage());
        this.refusal = refusal;
    }
}
