package com.daquv.quvi.controller;

import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextCreateRequest;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.context.ContextEditView;
import com.daquv.quvi.dto.sl.SavedWithCitationWarnings;
import com.daquv.quvi.dto.sl.SemanticContextEditRequest;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Semantic Context 쓰기 — Semantic Layer 의 쓰기라 Semantic Layer 를 Branch 에서 고치는 사람이 쓴다. 목록 읽기는
 * {@link SemanticLayerController} 에 있다.
 *
 * <p>판단은 여기 없다. 사람·version 의 판정과 "Semantic Context 항목에만 닿는다" 는 {@link AgentCustomContextService} 의
 * Semantic Context 진입이 한다 — 운영자 창구({@link ContextEditController})와 같은 core 라 상한·필수값·이름 규칙이 같다.
 */
@RestController
@RequestMapping("/semantic-layer/semantic-context")
@RequiredArgsConstructor
public class SemanticContextController {

    private final AgentCustomContextService customContextService;
    private final UniverseScopeGuard scopeGuard;
    private final SavedTextCitationWarnings citationWarnings;

    /** 등록·편집 화면이 고를 node 후보 — Agent 의 것과 같은 목록이다. version 과 무관하다. */
    @GetMapping("/nodes")
    public ResponseEntity<SuccessResponse<List<AgentCustomContextService.NodeOption>>> nodes() {
        return ok(AgentCustomContextService.nodeOptions());
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<AgentCustomContext>>> create(
            @RequestParam Long versionId,
            @RequestBody UniverseCustomContextCreateRequest request) {
        scopeGuard.requireVersion(versionId);
        AgentCustomContext created = customContextService.createSemanticContext(request.kind(), request.title(),
                request.description(), request.body(), request.priority(), versionId,
                agentTypes(request.agentTypes()), nodes(request.nodes()));
        return ok(new SavedWithCitationWarnings<>(created, citationWarnings.of(versionId, null,
                customContextService.readBody(created.getId()), null)));
    }

    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<Void>>> update(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestBody SemanticContextEditRequest request) {
        scopeGuard.requireVersion(versionId);
        String before = customContextService.readBody(id);
        customContextService.editSemanticContext(id, versionId, request.title(), request.body(),
                request.description(), agentTypes(request.agentTypes()), nodes(request.nodes()));
        return ok(new SavedWithCitationWarnings<>(null, citationWarnings.of(versionId, before,
                customContextService.readBody(id), null)));
    }

    @PostMapping("/{id}/active")
    public ResponseEntity<SuccessResponse<ContextEditView.ActiveResult>> setActive(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestBody Map<String, Boolean> body) {
        scopeGuard.requireVersion(versionId);
        return ok(new ContextEditView.ActiveResult(customContextService.setSemanticContextActive(id, versionId,
                Boolean.TRUE.equals(body.get("active")))));
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(
            @PathVariable Long id,
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        customContextService.deleteSemanticContext(id, versionId);
        return ok(null);
    }

    // null 은 "그대로", 빈 배열은 빈 집합 — 빈 집합의 거부는 service 가 한다.
    private static Set<AgentType> agentTypes(Set<AgentType> requested) {
        return requested == null ? null
                : requested.isEmpty() ? EnumSet.noneOf(AgentType.class) : EnumSet.copyOf(requested);
    }

    private static Set<NodeType> nodes(Set<NodeType> requested) {
        return requested == null ? null
                : requested.isEmpty() ? EnumSet.noneOf(NodeType.class) : EnumSet.copyOf(requested);
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }
}
