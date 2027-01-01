package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.SlTableOwnersRequest;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.SlTableOwnerService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Universe 의 Semantic Layer 승인 정책과 Semantic Table Owner. 읽기는 Semantic Layer 화면에 서는 역할까지, 쓰기는
 * Universe 운영(SecurityConfig 의 {@code /universes/**} 줄)이다.
 */
@RestController
@RequestMapping("/universes/{universeId}")
@RequiredArgsConstructor
public class SlGovernanceController {

    private final SlTableOwnerService ownerService;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping("/sl-governance")
    public ResponseEntity<SuccessResponse<SlTableOwnerService.Governance>> governance(@PathVariable Long universeId) {
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(ownerService.governanceOf(universeId)));
    }

    @PostMapping("/table-owners")
    public ResponseEntity<SuccessResponse<SlTableOwnerService.Governance>> replaceOwners(
            @PathVariable Long universeId, @RequestBody SlTableOwnersRequest request) {
        scopeGuard.requireUniverse(universeId);
        SlTableOwnersRequest body = request == null ? new SlTableOwnersRequest(null, null, null, null, null) : request;
        return ResponseEntity.ok(SuccessResponse.success(ownerService.replaceOwners(
                universeId, body.sourceId(), body.dbName(), body.schemaName(), body.tableName(), body.owners())));
    }
}
