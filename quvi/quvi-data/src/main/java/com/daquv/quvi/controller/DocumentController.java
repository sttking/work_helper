package com.daquv.quvi.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.document.DocumentRefreshRunner;

import lombok.RequiredArgsConstructor;

/**
 * Document Query — 문서를 정하는 SELECT 의 등록·수정·거두기·즉시 정합, 문장이 낸 문서 목록, 그리고 Document 의 name·description
 * 쓰기·되돌리기.
 *
 * <p>좌표는 요청이 아니라 인증 신원의 Universe 에서 유도한다. 문장은 ref 로 짚고 {@code versionId} 로 version 을 고른다 — 비우면
 * active main 이고, main 에 쓰면 거절되어 화면이 Branch 를 파서 다시 보낸다.
 */
@RestController
@RequestMapping("/document")
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentQueryService documentQueryService;
    private final DocumentEntryService documentEntryService;
    private final UniverseSourceViewService sourceViewService;
    private final SettingService settingService;
    private final DocumentRefreshRunner refreshRunner;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping("/queries")
    public ResponseEntity<SuccessResponse<List<DocumentQueryDtos.View>>> list(
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(
                documentQueryService.list(currentUniverseId(), scoped(versionId))));
    }

    /** 문장이 나갈 수 있는 DB Source — 소스를 여럿 든 Universe 에서 사람이 지목한다. */
    @GetMapping("/queries/sources")
    public ResponseEntity<SuccessResponse<List<UniverseSourceDto>>> sources() {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(sourceViewService.dbSourcesOf(currentUniverseId())));
    }

    @GetMapping("/queries/{id}")
    public ResponseEntity<SuccessResponse<DocumentQueryDtos.View>> get(@PathVariable Long id,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(
                documentQueryService.get(currentUniverseId(), scoped(versionId), id)));
    }

    /** 이 문장이 낸 문서 — 은퇴한 것 포함, 이 version 의 항목·생성 항목·drift·색인 상태. */
    @GetMapping("/queries/{id}/documents")
    public ResponseEntity<SuccessResponse<List<DocumentQueryDtos.DocumentView>>> documents(@PathVariable Long id,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(
                documentQueryService.documents(currentUniverseId(), scoped(versionId), id)));
    }

    /** 저장 없이 한 번 실행해 본다 — 계약·문서 수·앞 문서·경고. */
    @PostMapping("/queries/preview")
    public ResponseEntity<SuccessResponse<DocumentQueryDtos.Preview>> preview(
            @RequestParam(required = false) Long versionId,
            @RequestBody DocumentQueryDtos.SaveRequest request) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(documentQueryService.preview(
                currentUniverseId(), scoped(versionId), request, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/queries")
    public ResponseEntity<SuccessResponse<DocumentQueryDtos.SaveResult>> create(
            @RequestParam(required = false) Long versionId,
            @RequestBody DocumentQueryDtos.SaveRequest request) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(documentQueryService.create(
                currentUniverseId(), scoped(versionId), request, AuthContext.getCurrentUserId())));
    }

    /** 은퇴가 따르는 수정은 {@code confirmRetire} 없이 오면 저장하지 않고 규모만 돌려준다. */
    @PostMapping("/queries/{id}")
    public ResponseEntity<SuccessResponse<DocumentQueryDtos.SaveResult>> update(@PathVariable Long id,
            @RequestParam(required = false) Long versionId,
            @RequestBody DocumentQueryDtos.SaveRequest request) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(documentQueryService.update(
                currentUniverseId(), scoped(versionId), id, request, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/queries/{id}/delete")
    public ResponseEntity<SuccessResponse<DocumentQueryDtos.Deleted>> delete(@PathVariable Long id,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(
                documentQueryService.delete(currentUniverseId(), scoped(versionId), id)));
    }

    /**
     * active main 의 이 문장 하나로 정합을 지금 돈다 — 열거·name/description 쓰기. 실패해 기다리던 문서도 다시 쓴다. 다른 주체가
     * 이미 돌고 있으면 아무것도 하지 않고 {@code BUSY} 로 돌아온다.
     */
    @PostMapping("/queries/{id}/index")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> index(@PathVariable Long id) {
        AuthContext.requireCurator();
        DocumentQuery onMain = documentQueryService.require(currentUniverseId(), null, id);
        return ResponseEntity.ok(SuccessResponse.success(
                refreshRunner.run(onMain)
                        .<Map<String, Object>>map(r -> Map.of(
                                "status", "RAN",
                                "stood", r.stood(),
                                "refreshed", r.documents(),
                                "retired", r.retired(),
                                "indexed", r.indexed(),
                                "failed", r.failed()))
                        .orElse(Map.of("status", "BUSY"))));
    }

    /** 문서 하나의 항목을 이 version 에서 쓴다 — 비운 칸은 지금 값을 둔다. 인용 점검은 경고로 돌아온다. */
    @PostMapping("/entries/{documentId}")
    public ResponseEntity<SuccessResponse<DocumentEntryService.Written>> writeEntry(@PathVariable Long documentId,
            @RequestParam(required = false) Long versionId,
            @RequestBody DocumentQueryDtos.EntryRequest request) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(documentEntryService.write(currentUniverseId(),
                scoped(versionId), documentId, null, request.name(), request.description(),
                AuthContext.getCurrentUserId())));
    }

    /** 이 version 에서 쓴 항목을 지워 Document Indexer 의 항목으로 돌아간다. */
    @PostMapping("/entries/{documentId}/revert")
    public ResponseEntity<SuccessResponse<DocumentQueryDtos.DocumentView>> revertEntry(@PathVariable Long documentId,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(
                documentEntryService.revert(currentUniverseId(), scoped(versionId), documentId, null)));
    }

    /** 이 version 의 쓴 설명 중 서 있는 문서에 닿지 않는 인용 — 문서 이름 → 문제. */
    @GetMapping("/entries/citation-issues")
    public ResponseEntity<SuccessResponse<Map<String, List<String>>>> citationIssues(
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(
                documentEntryService.citationIssues(currentUniverseId(), scoped(versionId))));
    }

    /** 요청이 실어 온 version 이 이 사람의 Universe 것인가 — 비우면 active main 이라 따질 것이 없다. */
    private Long scoped(Long versionId) {
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return versionId;
    }

    private Long currentUniverseId() {
        return settingService.requireUniverseIdOf(AuthContext.getCurrentUserId());
    }
}
