package com.daquv.quvi.controller;

import com.daquv.quvi.dto.approval.ApprovalRuleBody;
import com.daquv.quvi.dto.approval.ApprovalRulesView;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.approval.ApprovalRuleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Universe 의 Approval Rule. 읽기는 Universe Admin·System Admin·Auditor, 쓰기는 Universe Admin·System Admin 이고 둘 다 Universe 게이트 안이다. */
@RestController
@RequestMapping("/universes/{universeId}/approval-rules")
@RequiredArgsConstructor
public class ApprovalRuleController {

    private final ApprovalRuleService service;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping
    public ResponseEntity<SuccessResponse<ApprovalRulesView>> rules(@PathVariable Long universeId) {
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(service.rulesOf(universeId)));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<ApprovalRulesView>> upsert(@PathVariable Long universeId,
                                                                    @RequestBody ApprovalRuleBody body) {
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(service.upsert(universeId, body.action(), body.source(),
                body.approverKind(), body.customRoleId(), body.maxDays())));
    }

    @PostMapping("/{action}/delete")
    public ResponseEntity<SuccessResponse<ApprovalRulesView>> delete(@PathVariable Long universeId,
                                                                    @PathVariable String action) {
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(service.delete(universeId, action)));
    }
}
