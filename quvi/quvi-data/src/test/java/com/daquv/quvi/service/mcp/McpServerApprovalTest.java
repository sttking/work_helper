package com.daquv.quvi.service.mcp;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.Request;
import com.daquv.quvi.service.mcp.McpServerVersionService.ServerView;
import com.daquv.quvi.service.mcp.McpServerVersionService.State;
import com.daquv.quvi.service.mcp.McpServerVersionService.Status;
import com.daquv.quvi.service.mcp.McpServerVersionService.VersionDetail;
import com.daquv.quvi.service.mcp.webhook.WebhookSecretStore;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;

/**
 * Purpose: invariant — 승인이 켜진 배포에서 MCP Server 의 등록·수정·삭제는 다른 사람이 승인하기 전까지 연결에
 * 닿지 않는다. 승인 전 등록은 꺼진 채라 발견이 보지 않고 켤 수도 없으며, 수정 요청은 쓰는 MCP Server Version 을 바꾸지 않고,
 * 자기가 올린 요청은 자기가 승인하지 못한다. 승인하면 그 MCP Server Version 이 쓰는 MCP Server Version 이 되고 앞의 것은 지난 MCP Server Version 이 된다.
 *
 * Rule: MC-C1, MC-I9, RV-C4, RV-I3
 */
class McpServerApprovalTest extends BaseIntegrationTest {

    private static final String REQUESTER = "mcp-requester";
    private static final String APPROVER = "mcp-approver";

    @Autowired private RemoteMcpServerRepository repository;
    @Autowired private RemoteMcpServerService serverService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private WebhookSecretStore webhookSecretStore;

    private McpServerVersionService service;

    @BeforeEach
    void approvalRequired() {
        service = new McpServerVersionService(repository, serverService, textStoreService, objectMapper, true,
                mock(CheckpointVersionService.class), mock(ToolPolicyService.class),
                mock(GuardrailPolicyService.class), webhookSecretStore);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void registrationStaysOffUntilAnotherPersonApproves() {
        loginAs(REQUESTER);
        ServerView requested = service.requestRegister(request("1.0.0", "https://mcp.example.internal/doc/mcp"));

        assertThat(requested.state()).isEqualTo(State.PENDING_REGISTRATION);
        assertThat(repository.findByEnabledTrue()).extracting("id").doesNotContain(requested.id());
        assertThatThrownBy(() -> service.setEnabled(requested.id(), true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.approve(requested.id(), 1)).isInstanceOf(BusinessException.class);

        loginAs(APPROVER);
        service.approve(requested.id(), 1);

        assertThat(repository.findByEnabledTrue()).extracting("id").contains(requested.id());
        assertThat(service.detail(requested.id()).state()).isEqualTo(State.ACTIVE);
    }

    /** 되돌리기 요청이 나중에 승인돼도 새 Resources Version 은 그 되돌리기의 출처를 단다(RV-C2·RV-C4). */
    @Test
    void aRevertApprovedLaterKeepsItsOrigin() {
        CheckpointVersionService versions = mock(CheckpointVersionService.class);
        McpServerVersionService tracked = new McpServerVersionService(repository, serverService, textStoreService,
                objectMapper, true, versions, mock(ToolPolicyService.class),
                mock(GuardrailPolicyService.class), webhookSecretStore);
        loginAs(REQUESTER);
        Long id = tracked.requestRegister(request("1.0.0", "https://mcp.example.internal/v1")).id();
        loginAs(APPROVER);
        tracked.approve(id, 1);
        loginAs(REQUESTER);
        tracked.requestUpdate(id, request("2.0.0", "https://mcp.example.internal/v2"));
        loginAs(APPROVER);
        tracked.approve(id, 2);

        // 되돌리기 호출 안에서 올린 요청 — 그 호출은 승인 전에 끝난다.
        loginAs(REQUESTER);
        when(versions.restoringFrom()).thenReturn("ver-entry-7");
        tracked.requestRestore(id, 1, "되돌리기");
        when(versions.restoringFrom()).thenReturn(null);
        loginAs(APPROVER);
        tracked.approve(id, 3);

        verify(versions).record(any(), any(), any(), any(), any(), eq("ver-entry-7"));
    }

    /** 승인이 꺼진 배포에서 정의와 켬·끔이 함께 다른 MCP Server 를 되돌리면 Resources Version 은 하나만 쌓이고 그 모습은 되돌린 대상이다(RV-I3). */
    @Test
    void aRevertOfDefinitionAndOnOffTogetherRecordsOneVersion() {
        CheckpointVersionService versions = mock(CheckpointVersionService.class);
        McpServerVersionService open = new McpServerVersionService(repository, serverService, textStoreService,
                objectMapper, false, versions, mock(ToolPolicyService.class),
                mock(GuardrailPolicyService.class), webhookSecretStore);
        loginAs(REQUESTER);
        Long id = open.requestRegister(request("1.0.0", "https://mcp.example.internal/v1")).id();
        open.requestUpdate(id, request("2.0.0", "https://mcp.example.internal/v2"));
        open.setEnabled(id, false);

        clearInvocations(versions);
        open.requestRestore(id, 1, "되돌리기", true);

        ArgumentCaptor<Map<String, Object>> after = ArgumentCaptor.forClass(Map.class);
        verify(versions, times(1)).record(any(), any(), after.capture(), any(), any(), any());
        verify(versions, never()).record(any(), any(), any(), any(), any());
        assertThat(after.getValue()).containsEntry("version", "1.0.0").containsEntry("enabled", true);
        assertThat(serverService.findById(id).isEnabled()).isTrue();
        assertThat(serverService.findById(id).getEndpoint()).isEqualTo("https://mcp.example.internal/v1");
    }

    @Test
    void updateRequestLeavesTheLiveConnectionUntilApproved() {
        loginAs(REQUESTER);
        Long id = service.requestRegister(request("1.0.0", "https://mcp.example.internal/v1")).id();
        loginAs(APPROVER);
        service.approve(id, 1);

        loginAs(REQUESTER);
        service.requestUpdate(id, request("2.0.0", "https://mcp.example.internal/v2"));
        assertThat(serverService.findById(id).getEndpoint()).isEqualTo("https://mcp.example.internal/v1");

        loginAs(APPROVER);
        service.approve(id, 2);
        assertThat(serverService.findById(id).getEndpoint()).isEqualTo("https://mcp.example.internal/v2");

        List<VersionDetail> versions = service.versions(id);
        assertThat(versions).extracting(v -> v.head().status()).containsExactly(Status.ACTIVE, Status.SUPERSEDED);
        assertThat(versions.get(0).head().version()).isEqualTo("2.0.0");
    }

    @Test
    void deletionWaitsForApproval() {
        loginAs(REQUESTER);
        Long id = service.requestRegister(request("1.0.0", "https://mcp.example.internal/doc/mcp")).id();
        loginAs(APPROVER);
        service.approve(id, 1);

        loginAs(REQUESTER);
        assertThat(service.requestDelete(id)).isPresent();
        assertThat(repository.findById(id)).isPresent();

        loginAs(APPROVER);
        assertThat(service.approve(id, 2)).isEmpty();
        assertThat(repository.findById(id)).isEmpty();
    }

    private static Request request(String version, String endpoint) {
        String serverJson = McpServerJson.generate("com.example/doc-search", version, "사내 문서 검색", endpoint);
        return new Request(serverJson, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static void loginAs(String userId) {
        UserFixtures.setAuthentication(UserFixtures.createUser(userId), UserFixtures.OPERATOR_ROLES);
    }
}
