package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.SlVersionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 자기 Universe 의 version 이력·Branch·PR 을 <b>읽는</b> 표면.
 *
 * <p>Branch 가 보이는 것과 Branch 를 쓰는 것은 여기서 자동으로 갈린다 — 전환·생성·머지·rebase·PR
 * 열기/닫기가 전부 POST 라 GET-only 인 이 prefix 에 애초에 못 들어온다. 쓰기는
 * {@link SlVersionController} 의 역할 문턱 뒤에 남는다.
 */
@RestController
@RequestMapping("/scope/semantic-layer/versions")
@RequiredArgsConstructor
public class ScopeVersionController {

    private final SlVersionService versionService;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<LayerVersion>>> listVersions() {
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.listVersionsForUniverse(scopeGuard.requireOwnUniverseId())));
    }

    @GetMapping("/main")
    public ResponseEntity<SuccessResponse<LayerVersion>> getMainVersion() {
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.getMainVersionForUniverse(scopeGuard.requireOwnUniverseId())));
    }

    @GetMapping("/main/history")
    public ResponseEntity<SuccessResponse<List<LayerVersion>>> getMainHistory() {
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.listMainHistoryForUniverse(scopeGuard.requireOwnUniverseId())));
    }

    @GetMapping("/branches")
    public ResponseEntity<SuccessResponse<BranchListResponse>> listBranches(
            @RequestParam(required = false) String status) {
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.listBranchesForUniverse(scopeGuard.requireOwnUniverseId(), status)));
    }

    @GetMapping("/prs")
    public ResponseEntity<SuccessResponse<List<LayerVersion>>> listPullRequests() {
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.listPullRequestsForUniverse(scopeGuard.requireOwnUniverseId())));
    }

    @GetMapping("/{id}/diff-main")
    public ResponseEntity<SuccessResponse<SlDiffResult>> diffBranchVsMain(@PathVariable Long id) {
        scopeGuard.requireVersion(id);
        Long mainVersionId = versionService.getMainVersionIdForBranch(id);
        return ResponseEntity.ok(SuccessResponse.success(versionService.diffVersions(mainVersionId, id)));
    }

    @GetMapping("/diff")
    public ResponseEntity<SuccessResponse<SlDiffResult>> diffVersions(
            @RequestParam Long fromVersionId,
            @RequestParam Long toVersionId) {
        scopeGuard.requireVersion(fromVersionId);
        scopeGuard.requireVersion(toVersionId);
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.diffVersions(fromVersionId, toVersionId)));
    }
}
