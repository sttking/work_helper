package com.daquv.quvi.chat.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.approval.ApprovalRequestPage;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.dto.approval.CapabilityView;
import com.daquv.quvi.dto.approval.DecisionBody;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.approval.ApprovalCapabilityService;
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

import java.util.Map;

/**
 * 결정하는 사람의 표면. 로그인한 누구나 들어오지만 호출마다 서비스가 그 사람이 그 신청을 결정할 수 있는지 저장소에서 다시 잰다 — 이
 * 클래스의 어느 매핑도 역할을 믿고 지나가지 않는다.
 */
@RestController
@RequestMapping("/chat/release-request")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatReleaseDecisionController {

    private final ApprovalRequestService service;
    private final ApprovalCapabilityService capability;

    /** {@code page} 는 0-based. */
    @GetMapping("/decidable")
    public ResponseEntity<SuccessResponse<ApprovalRequestPage>> decidable(@RequestParam(defaultValue = "0") int page,
                                                                         @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(SuccessResponse.success(service.decidable(AuthContext.getCurrentUserId(),
                ChatPaging.page(page), ChatPaging.size(size))));
    }

    @GetMapping("/decidable/count")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> count() {
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("count", service.decidableCount(AuthContext.getCurrentUserId()))));
    }

    @PostMapping("/decidable/{id}/approve")
    public ResponseEntity<SuccessResponse<ApprovalRequestView>> approve(
            @PathVariable Long id, @RequestBody(required = false) DecisionBody body) {
        DecisionBody decision = body == null ? new DecisionBody(null, null) : body;
        return ResponseEntity.ok(SuccessResponse.success(
                service.approve(id, AuthContext.getCurrentUserId(), decision.days(), decision.note())));
    }

    @PostMapping("/decidable/{id}/reject")
    public ResponseEntity<SuccessResponse<ApprovalRequestView>> reject(
            @PathVariable Long id, @RequestBody(required = false) DecisionBody body) {
        return ResponseEntity.ok(SuccessResponse.success(
                service.reject(id, AuthContext.getCurrentUserId(), body == null ? null : body.note())));
    }

    @PostMapping("/decidable/{id}/revoke")
    public ResponseEntity<SuccessResponse<ApprovalRequestView>> revoke(
            @PathVariable Long id, @RequestBody(required = false) DecisionBody body) {
        return ResponseEntity.ok(SuccessResponse.success(
                service.revoke(id, AuthContext.getCurrentUserId(), body == null ? null : body.note())));
    }

    @GetMapping("/capability")
    public ResponseEntity<SuccessResponse<CapabilityView>> capability() {
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(new CapabilityView(capability.canDecide(userId),
                service.takesRequests(userId), service.hasRequested(userId))));
    }
}
