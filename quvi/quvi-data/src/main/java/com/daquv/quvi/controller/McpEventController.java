package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.listfolder.ListFolderRequest;
import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.service.mcpevent.McpEventFolderService;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.mcpevent.McpEventConditionRequest;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.service.mcpevent.McpEventConditionService;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.service.mcpevent.McpEventRecipientSubscriptions;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * MCP Event — 운영자 console 의 MCP Event 화면 뒷단. 전부 운영자만, 그 사람이 선 Universe 의 것만. event 조건의 정의는 요청으로만
 * 바뀌고 승인돼야 쓰인다.
 */
@RestController
@RequestMapping("/mcp-event")
@RequiredArgsConstructor
public class McpEventController {

    private final McpEventConditionService service;
    private final McpEventRecipientSubscriptions recipientSubscriptions;
    private final SavedSqlService savedSqlService;
    private final McpEventFolderService folderService;

    // event 조건 폴더 — 조건의 정의 밖이라 요청·승인을 거치지 않는다. 모든 쓰기는 읽기와 같은 전체를 돌려준다 — 화면이 그것으로 다시 그린다.
    @GetMapping("/folders")
    public ResponseEntity<SuccessResponse<ListFolders>> folders() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.view(AuthContext.getCurrentUserId())));
    }

    @PostMapping("/folders")
    public ResponseEntity<SuccessResponse<ListFolders>> createFolder(@RequestBody ListFolderRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.create(AuthContext.getCurrentUserId(), request.name())));
    }

    @PostMapping("/folders/assign")
    public ResponseEntity<SuccessResponse<ListFolders>> assignFolder(@RequestBody ListFolderRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(
                folderService.assign(AuthContext.getCurrentUserId(), request.itemId(), request.folderId())));
    }

    @PostMapping("/folders/{folderId}")
    public ResponseEntity<SuccessResponse<ListFolders>> renameFolder(@PathVariable("folderId") String folderId,
                                                                   @RequestBody ListFolderRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.rename(AuthContext.getCurrentUserId(), folderId, request.name())));
    }

    @PostMapping("/folders/{folderId}/delete")
    public ResponseEntity<SuccessResponse<ListFolders>> deleteFolder(@PathVariable("folderId") String folderId) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.delete(AuthContext.getCurrentUserId(), folderId)));
    }

    @GetMapping("/conditions")
    public ResponseEntity<SuccessResponse<JsonNode>> conditions() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.list(AuthContext.getCurrentUserId())));
    }

    @PostMapping("/conditions")
    public ResponseEntity<SuccessResponse<JsonNode>> requestRegister(@RequestBody McpEventConditionRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.requestRegister(request, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/conditions/{id}")
    public ResponseEntity<SuccessResponse<JsonNode>> requestUpdate(@PathVariable("id") String id,
                                                                   @RequestBody McpEventConditionRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.requestUpdate(id, request, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/conditions/{id}/delete")
    public ResponseEntity<SuccessResponse<JsonNode>> requestDelete(@PathVariable("id") String id,
                                                                   @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        String memo = body == null || body.get("memo") == null ? null : String.valueOf(body.get("memo"));
        return ResponseEntity.ok(SuccessResponse.success(service.requestDelete(id, memo, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/conditions/{id}/enabled")
    public ResponseEntity<SuccessResponse<JsonNode>> setEnabled(@PathVariable("id") String id,
                                                                @RequestBody Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        return ResponseEntity.ok(SuccessResponse.success(service.setEnabled(id, enabled, AuthContext.getCurrentUserId())));
    }

    @GetMapping("/conditions/{id}/revisions")
    public ResponseEntity<SuccessResponse<List<McpEventEntry.Revision>>> revisions(@PathVariable("id") String id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.revisions(id, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/conditions/{id}/revisions/{revision}/approve")
    public ResponseEntity<SuccessResponse<JsonNode>> approve(@PathVariable("id") String id,
                                                             @PathVariable("revision") int revision) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.approve(id, revision, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/conditions/{id}/revisions/{revision}/reject")
    public ResponseEntity<SuccessResponse<JsonNode>> reject(@PathVariable("id") String id,
                                                            @PathVariable("revision") int revision,
                                                            @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        String note = body == null || body.get("note") == null ? null : String.valueOf(body.get("note"));
        return ResponseEntity.ok(SuccessResponse.success(service.reject(id, revision, note, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/preview")
    public ResponseEntity<SuccessResponse<JsonNode>> preview(@RequestBody McpEventConditionRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.preview(request)));
    }

    @PostMapping("/test")
    public ResponseEntity<SuccessResponse<JsonNode>> test(@RequestBody McpEventConditionRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.test(request, AuthContext.getCurrentUserId())));
    }

    @GetMapping("/subscriptions")
    public ResponseEntity<SuccessResponse<JsonNode>> subscriptions() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(service.subscriptions(AuthContext.getCurrentUserId())));
    }

    /** [받는 곳으로 구독] — 구독한 사람은 부른 운영자다. */
    @PostMapping("/subscriptions")
    public ResponseEntity<SuccessResponse<Map<String, String>>> subscribeRecipient(@RequestBody JsonNode body) {
        AuthContext.requireUniverseAdminAccess();
        String id = recipientSubscriptions.subscribe(AuthContext.getCurrentUserId(), body.path("conditionId").asText(null),
                body.get("arguments"), body.path("recipient").asText(null));
        return ResponseEntity.ok(SuccessResponse.success(Map.of("id", id)));
    }

    @GetMapping("/recipients")
    public ResponseEntity<SuccessResponse<JsonNode>> recipients() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(recipientSubscriptions.recipients(AuthContext.getCurrentUserId())));
    }

    /** 조건 SQL 을 채울 저장된 SQL — DB 화면이 보여 주는 그대로(내 것과 이 Universe 에 공유된 것). */
    // 화면은 본문을 요청 폼에 복사할 뿐이다 — 조건이 저장된 SQL 을 가리키면, 소유자가 고치는 순간 승인받은 조건이 승인 없이 다른 SQL 이 된다.
    @GetMapping("/saved-sql")
    public ResponseEntity<SuccessResponse<List<SavedSqlResponse>>> savedSql() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(savedSqlService.list(AuthContext.getCurrentUserId())));
    }

    @PostMapping("/subscriptions/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> cut(@PathVariable("id") String id) {
        AuthContext.requireUniverseAdminAccess();
        service.cut(id, AuthContext.getCurrentUserId());
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
