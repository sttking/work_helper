package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.Request;
import com.daquv.quvi.service.mcp.McpServerVersionService.ServerView;
import com.daquv.quvi.service.mcp.McpToolDiscoveryService;
import com.daquv.quvi.service.mcp.RemoteMcpServerService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — Webhook 비밀 헤더의 값은 MCP Server Version 에 들어가지 않는다. 정의에 실어 보내도 버려지고,
 * 전용 요청으로 저장한 값은 암호화돼 따로 살며, 이력·승인 화면·목록·상세가 내는 어떤 응답에도 나타나지 않는다(이름과
 * "저장됨" 만). 정의에서 빠진 비밀 헤더의 값은 승인·반려 때 지워져, 같은 이름을 값 없이 다시 넣어도 옛 값이 나가지
 * 않는다. 자격증명 이름의 헤더를 비밀로 두지 않으면 거절한다. 그리고 승인이 켜진 배포에서 Webhook 은 다른 사람이
 * 승인하고 켜져 있어야만 보낼 수 있고, 켜져 있어도 발견·연결이 보지 않는다.
 *
 * Rule: MC-I12, MC-I13, MC-I11
 */
class WebhookSecretOutsideVersionTest extends BaseIntegrationTest {

    private static final String REQUESTER = "wh-requester";
    private static final String APPROVER = "wh-approver";
    private static final String SECRET = "Bearer sk-live-very-secret-42";
    private static final String LEAK = "Bearer leaked-through-definition";

    @Autowired private RemoteMcpServerRepository repository;
    @Autowired private RemoteMcpServerService serverService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private WebhookSecretStore secretStore;
    @Autowired private McpToolDiscoveryService discoveryService;

    private McpServerVersionService service;

    @BeforeEach
    void approvalRequired() {
        service = new McpServerVersionService(repository, serverService, textStoreService, objectMapper, true,
                mock(CheckpointVersionService.class), mock(ToolPolicyService.class),
                mock(GuardrailPolicyService.class), secretStore);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void secretValueNeverAppearsInVersionsApprovalOrViews() throws Exception {
        loginAs(REQUESTER);
        ServerView created = service.requestRegister(request("https://hooks.example.com/fire"));
        service.setWebhookSecrets(created.id(), Map.of("Authorization", SECRET));
        loginAs(APPROVER);
        service.approve(created.id(), 1);

        String everythingShown = objectMapper.writeValueAsString(List.of(service.versions(created.id()),
                service.detail(created.id()), service.catalog()));
        String storedLog = textStoreService.read(TextStoreEntityType.MCP_SERVER_VERSION,
                String.valueOf(created.id()), "log");

        assertThat(everythingShown).doesNotContain(SECRET).doesNotContain(LEAK).doesNotContain("sk-live");
        assertThat(storedLog).doesNotContain(SECRET).doesNotContain(LEAK);
        assertThat(service.detail(created.id()).storedSecretHeaders()).containsExactly("Authorization");
        // 테스트 배포는 키가 있다 — 저장된 칸은 암호문이고, 보낼 때만 열린다.
        assertThat(textStoreService.read(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(created.id()),
                "secrets")).doesNotContain(SECRET);
        assertThat(secretStore.open(created.id())).containsEntry("authorization", SECRET);
    }

    @Test
    void droppingSecretHeaderDropsItsValueSoReAddingItDoesNotSendTheOldOne() {
        loginAs(REQUESTER);
        Long id = service.requestRegister(request("https://hooks.example.com/fire")).id();
        service.setWebhookSecrets(id, Map.of("Authorization", SECRET));
        loginAs(APPROVER);
        service.approve(id, 1);

        loginAs(REQUESTER);
        service.requestUpdate(id, request("https://hooks.example.com/fire", List.of()));
        assertThat(secretStore.open(id)).containsEntry("authorization", SECRET);
        loginAs(APPROVER);
        service.approve(id, 2);
        assertThat(secretStore.open(id)).isEmpty();

        loginAs(REQUESTER);
        service.requestUpdate(id, request("https://hooks.example.com/fire"));
        loginAs(APPROVER);
        service.approve(id, 3);
        assertThat(service.detail(id).storedSecretHeaders()).isEmpty();
        assertThat(secretStore.open(id)).doesNotContainKey("authorization");
    }

    @Test
    void withdrawnRequestTakesTheValueOfItsNewSecretHeaderWithIt() {
        loginAs(REQUESTER);
        Long id = service.requestRegister(request("https://hooks.example.com/fire", List.of())).id();
        loginAs(APPROVER);
        service.approve(id, 1);

        loginAs(REQUESTER);
        service.requestUpdate(id, request("https://hooks.example.com/fire"));
        service.setWebhookSecrets(id, Map.of("Authorization", SECRET));
        service.reject(id, 2, null);

        assertThat(secretStore.open(id)).isEmpty();
    }

    @Test
    void credentialHeaderMustBeSecret() {
        loginAs(REQUESTER);
        WebhookDefinition plainAuth = new WebhookDefinition("n", "d", "https://hooks.example.com/fire",
                List.of(new WebhookDefinition.Header("Authorization", "Bearer x", false)), "{}");

        assertThatThrownBy(() -> service.requestRegister(new Request(null, null, null, null, null, "wh_plain", null,
                null, null, null, null, plainAuth))).isInstanceOf(BusinessException.class);
    }

    @Test
    void sendWaitsForAnotherPersonsApprovalAndTheSwitch() {
        WebhookSender sender = new WebhookSender(service, secretStore, new EgressHttpClient(1000),
                mock(AuditLogService.class), 1000);
        loginAs(REQUESTER);
        Long id = service.requestRegister(request("https://hooks.example.com/fire")).id();

        assertThat(sender.send("wh_gate", WebhookVariables.sample(), null).ok()).isFalse();
        assertThatThrownBy(() -> service.approve(id, 1)).isInstanceOf(BusinessException.class);

        loginAs(APPROVER);
        service.approve(id, 1);
        service.setEnabled(id, false);

        assertThat(sender.send("wh_gate", WebhookVariables.sample(), null).status()).isNull();
        service.setEnabled(id, true);
        assertThat(repository.findByEnabledTrue()).extracting("id").contains(id);
        assertThat(McpToolDiscoveryService.connectable(repository.findByEnabledTrue())).extracting("id")
                .doesNotContain(id);
        assertThatThrownBy(() -> discoveryService.refresh(serverService.findById(id)))
                .isInstanceOf(BusinessException.class);
    }

    private static Request request(String url) {
        return request(url, List.of(new WebhookDefinition.Header("Authorization", LEAK, true)));
    }

    private static Request request(String url, List<WebhookDefinition.Header> secretHeaders) {
        List<WebhookDefinition.Header> headers = new ArrayList<>(secretHeaders);
        headers.add(new WebhookDefinition.Header("anthropic-version", "2023-06-01", false));
        WebhookDefinition definition = new WebhookDefinition("routine-daily-sales", "매출 이상 시 Routine 실행", url,
                headers, "{\"text\": \"[{{event.name}}] {{rows.count}} rows\"}");
        return new Request(null, null, null, null, null, "wh_gate", null, null, null, null, null, definition);
    }

    private static void loginAs(String userId) {
        UserFixtures.setAuthentication(UserFixtures.createUser(userId), UserFixtures.OPERATOR_ROLES);
    }
}
