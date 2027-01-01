package com.daquv.quvi.controller;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.listfolder.ListFolderRequest;
import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.service.notification.NotificationRecipientFolderService;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.notification.NotificationConditionCheck;
import com.daquv.quvi.dto.notification.NotificationConditionRequest;
import com.daquv.quvi.dto.notification.NotificationGuardrailsRequest;
import com.daquv.quvi.dto.notification.NotificationIssueAlertRequest;
import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.dto.notification.NotificationMailStyleRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestResult;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.notification.NotificationLedger;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** 알림 설정 — 운영자 console 의 창구. 전부 Universe Admin 이상, 그 사람이 선 Universe 의 것만. 메일 통로 설정만 배포 전체라 System Admin. */
@RestController
@RequestMapping("/notification-settings")
@Slf4j
@RequiredArgsConstructor
public class NotificationSettingsController {

    private final NotificationSettingsService service;
    private final NotificationRecipientFolderService folderService;
    private final QuFeedThreadService quFeedThreads;

    @GetMapping
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> view() {
        return ok(service.view(me()));
    }

    @GetMapping("/recent")
    public ResponseEntity<SuccessResponse<List<NotificationLedger.RecentEntry>>> recent() {
        return ok(service.recent(me()));
    }

    @PostMapping("/guardrails")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> saveGuardrails(
            @RequestBody NotificationGuardrailsRequest request) {
        return ok(service.saveGuardrails(me(), request));
    }

    /** Universe 마다라 보내기 전 조건과 같이 Universe Admin 이상. */
    @PostMapping("/mail-style")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> saveMailStyle(
            @RequestBody NotificationMailStyleRequest request) {
        return ok(service.saveMailStyle(me(), request));
    }

    /** 배포 전체 한 벌이라 System Admin 만 — DB Source 의 접속 정보와 같은 무게다. */
    @PostMapping("/mail")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> saveMail(@RequestBody NotificationMailRequest request) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ok(service.saveMail(me(), request));
    }

    @PostMapping("/mail/test")
    public ResponseEntity<SuccessResponse<NotificationMailTestResult>> testMail(
            @RequestBody NotificationMailTestRequest request) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ok(service.testMail(request));
    }

    @PostMapping("/mail/delete")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> clearMail() {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ok(service.clearMail(me()));
    }

    // 받는 곳 폴더 — `/recipients/{id}` 줄과 겹치지 않게 자기 줄에 둔다. 모든 쓰기는 읽기와 같은 전체를 돌려준다 — 화면이 그것으로 다시 그린다.
    @GetMapping("/recipient-folders")
    public ResponseEntity<SuccessResponse<ListFolders>> folders() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.view(AuthContext.getCurrentUserId())));
    }

    @PostMapping("/recipient-folders")
    public ResponseEntity<SuccessResponse<ListFolders>> createFolder(@RequestBody ListFolderRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.create(AuthContext.getCurrentUserId(), request.name())));
    }

    @PostMapping("/recipient-folders/assign")
    public ResponseEntity<SuccessResponse<ListFolders>> assignFolder(@RequestBody ListFolderRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(
                folderService.assign(AuthContext.getCurrentUserId(), request.itemId(), request.folderId())));
    }

    @PostMapping("/recipient-folders/{folderId}")
    public ResponseEntity<SuccessResponse<ListFolders>> renameFolder(@PathVariable("folderId") String folderId,
                                                                   @RequestBody ListFolderRequest request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.rename(AuthContext.getCurrentUserId(), folderId, request.name())));
    }

    @PostMapping("/recipient-folders/{folderId}/delete")
    public ResponseEntity<SuccessResponse<ListFolders>> deleteFolder(@PathVariable("folderId") String folderId) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(folderService.delete(AuthContext.getCurrentUserId(), folderId)));
    }

    @PostMapping("/recipients")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> createRecipient(
            @RequestBody NotificationRecipientRequest request) {
        String user = me();
        return ok(saveRecipient(user, null, request.name(), request));
    }

    @PostMapping("/recipients/{id}")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> updateRecipient(
            @PathVariable("id") String id, @RequestBody NotificationRecipientRequest request) {
        String user = me();
        String before = nameOf(service.view(user), id);
        NotificationSettingsView after = saveRecipient(user, id, before != null ? before : request.name(), request);
        if (!NotificationSettings.sameName(before, nameOf(after, id))) {
            endThreads(after.universeId(), before);
        }
        return ok(after);
    }

    @PostMapping("/recipients/{id}/delete")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> deleteRecipient(@PathVariable("id") String id) {
        String before = nameOf(service.view(me()), id);
        NotificationSettingsView after = service.deleteRecipient(me(), id);
        endThreads(after.universeId(), before);
        return ok(after);
    }

    // 막힌 저장의 줄이 "HTTP 400" 과 경로만 남으면 막은 사람이 까닭을 찾으려 요청 글을 펼쳐야 한다 — 창에 띄운 문장을 Reason 으로 남긴다.
    private NotificationSettingsView saveRecipient(String user, String id, String name,
                                                   NotificationRecipientRequest request) {
        if (name != null && !name.isBlank()) {
            AuditLogFilter.markTarget(AuditTargetNamer.recipient(name));
        }
        try {
            return service.saveRecipient(user, id, request);
        } catch (BusinessException e) {
            AuditLogFilter.markRefused(e.getMessage());
            throw e;
        }
    }

    private static String nameOf(NotificationSettingsView v, String id) {
        return v.recipients().stream().filter(r -> id.equals(r.getId())).map(NotificationSettings.Recipient::getName)
                .findFirst().orElse(null);
    }

    // 알림은 받는 곳을 이름으로 고르므로 이름이 사라지면 그 이름의 QuFeed Issue 가 끝난다. 닫지 못해도 받는 곳은 이미 바뀌었다.
    private void endThreads(Long universeId, String name) {
        if (name == null) {
            return;
        }
        try {
            quFeedThreads.endNotificationThreads(universeId, me(), name, null);
        } catch (RuntimeException e) {
            log.warn("받는 곳 '{}' 의 QuFeed Issue 를 닫지 못했다 (universeId={}): {}", name, universeId, e.toString());
        }
    }

    @PostMapping("/recipients/{id}/issue-alert")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> saveIssueAlert(
            @PathVariable("id") String id, @RequestBody NotificationIssueAlertRequest request) {
        return ok(service.saveIssueAlert(me(), id, request));
    }

    @PostMapping("/recipients/{id}/conditions")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> requestCondition(
            @PathVariable("id") String id, @RequestBody NotificationConditionRequest request) {
        return ok(service.requestCondition(me(), id, null, request));
    }

    @PostMapping("/recipients/{id}/conditions/{conditionId}")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> requestConditionUpdate(
            @PathVariable("id") String id, @PathVariable("conditionId") String conditionId,
            @RequestBody NotificationConditionRequest request) {
        return ok(service.requestCondition(me(), id, conditionId, request));
    }

    @PostMapping("/recipients/{id}/conditions/{conditionId}/delete")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> requestConditionDelete(
            @PathVariable("id") String id, @PathVariable("conditionId") String conditionId) {
        return ok(service.requestConditionDelete(me(), id, conditionId));
    }

    @PostMapping("/recipients/{id}/conditions/{conditionId}/approve")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> approve(
            @PathVariable("id") String id, @PathVariable("conditionId") String conditionId,
            @RequestParam("requestedAt") Instant requestedAt) {
        return ok(service.approve(me(), id, conditionId, requestedAt));
    }

    @PostMapping("/recipients/{id}/conditions/{conditionId}/reject")
    public ResponseEntity<SuccessResponse<NotificationSettingsView>> reject(
            @PathVariable("id") String id, @PathVariable("conditionId") String conditionId,
            @RequestParam("requestedAt") Instant requestedAt) {
        return ok(service.reject(me(), id, conditionId, requestedAt));
    }

    @PostMapping("/recipients/{id}/conditions/{conditionId}/test")
    public ResponseEntity<SuccessResponse<NotificationConditionCheck>> test(
            @PathVariable("id") String id, @PathVariable("conditionId") String conditionId,
            @RequestParam(value = "pending", defaultValue = "false") boolean pending) {
        return ok(service.testCondition(me(), id, conditionId, pending));
    }

    private static String me() {
        AuthContext.requireUniverseAdminAccess();
        return AuthContext.getCurrentUserId();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T body) {
        return ResponseEntity.ok(SuccessResponse.success(body));
    }
}
