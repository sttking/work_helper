package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.mcp.McpConnectivityTester;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpToolDiscoveryService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.RemoteMcpServerService;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;
import com.daquv.quvi.service.mcp.webhook.WebhookSendResult;
import com.daquv.quvi.service.mcp.webhook.WebhookSender;
import com.daquv.quvi.service.mcp.webhook.WebhookTemplate;
import com.daquv.quvi.service.mcp.webhook.WebhookUsageSource;
import com.daquv.quvi.service.mcp.webhook.WebhookUsages;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 우리가 <b>무는</b> 원격 MCP Server 카탈로그.
 *
 * <p>함정: {@code McpServerController} 와 헷갈리지 말 것 — 그쪽은 우리가 서버 노릇 하는 표면이다.
 *
 * <p>등록·수정·삭제는 MCP Server Version 요청이고 승인돼야 반영된다 — {@link McpServerVersionService}.
 *
 * <p>서버 연결만 다룬다. 도구 목록은 발견(tools/list) 결과라 여기서 정의하지 않고, node 별 도구
 * 선택은 pipeline 소관이다.
 *
 * <p>Webhook 도 같은 목록·같은 MCP Server Version 요청으로 선다. 그 시험은 연결 시험이 아니라 [시험 발송]이다.
 */
@Slf4j
@RestController
@RequestMapping("/mcp-servers")
@RequiredArgsConstructor
public class RemoteMcpServerController {

    private final RemoteMcpServerService remoteMcpServerService;
    private final McpServerVersionService versionService;
    private final McpConnectivityTester mcpConnectivityTester;
    private final McpToolDiscoveryService discoveryService;
    private final McpToolRegistry toolRegistry;
    private final WebhookSender webhookSender;
    private final WebhookUsages webhookUsages;
    private final McpOAuthService oauthService;

    @GetMapping
    public ResponseEntity<SuccessResponse<McpServerVersionService.CatalogView>> list() {
        AuthContext.requireUniverseAdminAccess();
        McpServerVersionService.Catalog catalog = versionService.catalog();
        return ResponseEntity.ok(SuccessResponse.success(
                new McpServerVersionService.CatalogView(catalog.approvalRequired(), oauthService.callbackUrl(),
                        catalog.servers())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> detail(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(versionService.detail(id)));
    }

    @GetMapping("/{id}/versions")
    public ResponseEntity<SuccessResponse<List<McpServerVersionService.VersionDetail>>> versions(
            @PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(versionService.versions(id)));
    }

    /** 저장 전 server.json 을 읽어 본다 — 틀려도 200 이고 사유가 본문에 실린다(폼 옆에 그대로 그린다). */
    @PostMapping("/server-json/preview")
    public ResponseEntity<SuccessResponse<McpServerVersionService.Preview>> preview(
            @RequestBody Map<String, String> body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(versionService.preview(body.get("serverJson"))));
    }

    /** 등록 요청. 승인이 꺼진 배포에서는 그 자리에서 반영된다. */
    @PostMapping
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> create(
            @RequestBody McpServerVersionService.Request request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(versionService.requestRegister(request)));
    }

    /** 새 MCP Server Version 요청. */
    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> update(@PathVariable Long id,
            @RequestBody McpServerVersionService.Request request) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(versionService.requestUpdate(id, request)));
    }

    @PostMapping("/{id}/versions/{revision}/restore")
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> restore(@PathVariable Long id,
            @PathVariable int revision, @RequestBody(required = false) Map<String, String> body) {
        AuthContext.requireUniverseAdminAccess();
        String memo = body == null ? null : body.get("memo");
        return ResponseEntity.ok(SuccessResponse.success(versionService.requestRestore(id, revision, memo)));
    }

    /** 본문이 null 이면 서버가 지워졌다(삭제 승인). */
    @PostMapping("/{id}/versions/{revision}/approve")
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> approve(@PathVariable Long id,
            @PathVariable int revision) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(versionService.approve(id, revision).orElse(null)));
    }

    @PostMapping("/{id}/versions/{revision}/reject")
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> reject(@PathVariable Long id,
            @PathVariable int revision, @RequestBody(required = false) Map<String, String> body) {
        AuthContext.requireUniverseAdminAccess();
        String note = body == null ? null : body.get("note");
        return ResponseEntity.ok(SuccessResponse.success(versionService.reject(id, revision, note)));
    }

    /** 켬/끔 — MCP Server Version 밖이라 바로 반영된다. */
    @PostMapping("/{id}/enabled")
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> setEnabled(@PathVariable Long id,
            @RequestBody Map<String, Boolean> body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.setEnabled(id, Boolean.TRUE.equals(body.get("enabled")))));
    }

    /**
     * OAuth client secret 은 본문 필드로 안 받는다 — 다른 필드와 섞이면 부분 갱신이 비밀을 지우거나
     * 마스킹 문자열을 저장한다.
     */
    @PostMapping("/{id}/oauth-secret")
    public ResponseEntity<SuccessResponse<Void>> setOauthSecret(@PathVariable Long id,
            @RequestBody Map<String, String> body) {
        AuthContext.requireUniverseAdminAccess();
        versionService.setOauthClientSecret(id, body.get("secret"));
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /** 삭제 요청. 본문이 null 이면 지워졌다 — 승인이 꺼졌거나, 승인된 적 없는 등록이었다. */
    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<McpServerVersionService.ServerView>> delete(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(versionService.requestDelete(id).orElse(null)));
    }

    /**
     * 저장 전 좌표로 붙어 본다 — db·file 소스의 {@code /test} 와 같은 자리다.
     *
     * <p>저장된 비밀을 끌어오지 않는다(그쪽 둘과 갈리는 지점): 이 시험은 {@code initialize}/
     * {@code tools/list} 만 하는데 그 둘은 무신원 호출이라 OAuth 자격이 실리지 않는다. 즉 시험에
     * 필요한 값은 전부 화면이 보낸 좌표 안에 있다.
     */
    @PostMapping("/test")
    public ResponseEntity<SuccessResponse<ConnectivityTestResult>> testDraft(
            @RequestBody McpServerVersionService.Request draft) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(mcpConnectivityTester.test(versionService.draft(draft))));
    }

    /** 저장된 행 그대로 — 목록의 시험 버튼. */
    @PostMapping("/{id}/test")
    public ResponseEntity<SuccessResponse<ConnectivityTestResult>> test(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        RemoteMcpServer server = remoteMcpServerService.findById(id);
        // 연결 시험은 initialize 를 POST 한다 — Webhook URL 에 그것이 한 번 발송으로 닿는다.
        if (server.getTransport() == McpTransport.WEBHOOK) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Webhook 은 [시험 발송] 으로 시험합니다");
        }
        return ResponseEntity.ok(SuccessResponse.success(mcpConnectivityTester.test(server)));
    }

    /** 본문 템플릿을 가짜 값으로 채워 본다 — 틀려도 200 이고 사유가 본문에 실린다(폼 옆에 그대로 그린다). */
    @PostMapping("/webhook-preview")
    public ResponseEntity<SuccessResponse<WebhookTemplate.Preview>> previewWebhook(
            @RequestBody Map<String, String> body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(WebhookTemplate.preview(body.get("bodyTemplate"))));
    }

    /** 저장 전 정의로 한 번 보낸다. 행 자리에는 가짜 값이 들어간다. */
    @PostMapping("/webhook-test")
    public ResponseEntity<SuccessResponse<WebhookSendResult>> testWebhookDraft(@RequestBody WebhookSender.DraftTest body) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(
                webhookSender.testDraft(body.webhook(), WebhookSender.SecretValue.byName(body.secrets()), body.id())));
    }

    /** 지금 쓰는 정의로 한 번 보낸다 — 목록·상세의 [시험 발송]. */
    @PostMapping("/{id}/webhook-test")
    public ResponseEntity<SuccessResponse<WebhookSendResult>> testWebhook(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(webhookSender.testStored(id)));
    }

    /** 비밀 헤더 값 — MCP Server Version 밖이라 바로 반영된다. 빈 값은 저장된 값을 그대로 둔다. */
    @PostMapping("/{id}/webhook-secrets")
    public ResponseEntity<SuccessResponse<Void>> setWebhookSecrets(@PathVariable Long id,
            @RequestBody WebhookSender.SecretValues body) {
        AuthContext.requireUniverseAdminAccess();
        versionService.setWebhookSecrets(id, WebhookSender.SecretValue.byName(body.secrets()));
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    @GetMapping("/{id}/webhook-usages")
    public ResponseEntity<SuccessResponse<List<WebhookUsageSource.Usage>>> webhookUsages(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(webhookUsages.of(versionService.webhook(id).alias())));
    }


    /** 도구 재발견. 실은 도구 수와 이름 규칙 때문에 싣지 않은 도구를 돌려준다. */
    @PostMapping("/{id}/refresh")
    public ResponseEntity<SuccessResponse<McpToolRegistry.Discovered>> refresh(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        discoveryService.refresh(remoteMcpServerService.findById(id));
        return ResponseEntity.ok(SuccessResponse.success(toolRegistry.discovered(id)));
    }

    /** 이 instance 의 마지막 발견 — 상세 화면이 싣지 않은 도구를 경고로 세운다. */
    @GetMapping("/{id}/tools")
    public ResponseEntity<SuccessResponse<McpToolRegistry.Discovered>> tools(@PathVariable Long id) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(toolRegistry.discovered(id)));
    }
}
