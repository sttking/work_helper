package com.daquv.quvi.chat.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.approval.ApprovalRequestPage;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.dto.approval.ReleaseRequestBody;
import com.daquv.quvi.dto.approval.ReleaseStatus;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.approval.ApprovalRequestService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 신청자 본인의 Masking Release 표면 — 신청하고, 자기 신청을 보고, 취소한다. 결정하는 사람의 표면은 다른 자리다
 * ({@link ChatReleaseDecisionController}): 문턱이 다른 매핑을 한 클래스에 섞지 않는다.
 */
@RestController
@RequestMapping("/chat/release-request")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatReleaseRequestController {

    private final ApprovalRequestService service;

    @PostMapping
    public ResponseEntity<SuccessResponse<ApprovalRequestView>> request(@RequestBody ReleaseRequestBody body) {
        return ResponseEntity.ok(SuccessResponse.success(service.request(AuthContext.getCurrentUserId(),
                body.workflowId(), body.itemIndex(), body.reason(), body.days())));
    }

    /** {@code page} 는 0-based. */
    @GetMapping("/mine")
    public ResponseEntity<SuccessResponse<ApprovalRequestPage>> mine(@RequestParam(defaultValue = "0") int page,
                                                                    @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(SuccessResponse.success(service.mine(AuthContext.getCurrentUserId(),
                ChatPaging.page(page), ChatPaging.size(size))));
    }

    @GetMapping("/mine/{id}")
    public ResponseEntity<SuccessResponse<ApprovalRequestView>> mineOne(@PathVariable Long id) {
        return ResponseEntity.ok(SuccessResponse.success(service.mineOne(AuthContext.getCurrentUserId(), id)));
    }

    @PostMapping("/mine/{id}/cancel")
    public ResponseEntity<SuccessResponse<ApprovalRequestView>> cancel(@PathVariable Long id) {
        return ResponseEntity.ok(SuccessResponse.success(service.cancel(id, AuthContext.getCurrentUserId())));
    }

    @GetMapping("/for-result")
    public ResponseEntity<SuccessResponse<ReleaseStatus>> forResult(@RequestParam String workflowId,
                                                                   @RequestParam int itemIndex) {
        return ResponseEntity.ok(SuccessResponse.success(
                service.forResult(AuthContext.getCurrentUserId(), workflowId, itemIndex)));
    }
}
