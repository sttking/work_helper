package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.DriftWatchRequest;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.drift.DriftWatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Semantic Layer 화면의 Drift 탭. 읽기는 그 화면을 여는 누구에게나, 쓰기(켬/끔)는 운영자(Universe Admin·System Admin)
 * 에게만 — 고객 DB 를 주기적으로 읽는 결정이라서다. 어느 쪽이든 Universe 는 부른 사람의 것이어야 한다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/semantic-layer/drift")
public class SlDriftWatchController {

    private final UniverseScopeGuard scopeGuard;
    private final DriftWatchService service;

    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> view(@RequestParam Long universeId) {
        scopeGuard.requireUniverse(universeId);
        Map<String, Object> view = service.view(universeId);
        // 화면이 쓰기 손잡이를 세울지 정한다 — 쓰기의 권한 판정과 같은 식이라 화면과 서버가 갈리지 않는다.
        view.put("canOperate", AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(view));
    }

    @PostMapping("/settings")
    public ResponseEntity<SuccessResponse<Void>> saveSettings(@RequestBody DriftWatchRequest request) {
        scopeGuard.requireUniverse(request.getUniverseId());
        AuthContext.requireUniverseAdminAccess();
        service.saveSettings(request.getUniverseId(), Boolean.TRUE.equals(request.getEnabled()), request.getDisabledSources());
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
