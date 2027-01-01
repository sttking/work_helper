package com.daquv.quvi.service.approval;

import com.daquv.quvi.exception.ApprovalRefusal;

import java.util.Optional;

/** Masking Release 의 신청이 가리킬 수 있는 결과인가 — 신청 하나의 범위는 질문한 사람의 turn 이 낸 결과 한 항목이다. */
public interface ReleaseTargets {

    /** 거절하는 까닭, 신청해도 되면 empty. */
    Optional<ApprovalRefusal> refusal(String userId, String workflowId, int itemIndex);
}
