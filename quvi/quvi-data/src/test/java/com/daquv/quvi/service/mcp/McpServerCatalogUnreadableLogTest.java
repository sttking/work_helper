package com.daquv.quvi.service.mcp;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.Request;
import com.daquv.quvi.service.mcp.McpServerVersionService.ServerView;
import com.daquv.quvi.service.mcp.webhook.WebhookSecretStore;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: incident — 2026-11-01 (#2644), MCP Server 하나의 MCP Server Version 이력을 읽지 못하면 MCP Server 목록이
 * 통째로 뜨지 않았다. 목록은 그 서버를 지금 행의 모습으로 보이고, 이력을 고쳐 쓰는 요청은 깨진 이력을 덮지 않고 실패한다.
 */
class McpServerCatalogUnreadableLogTest extends BaseIntegrationTest {

    @Autowired private RemoteMcpServerRepository repository;
    @Autowired private RemoteMcpServerService serverService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private WebhookSecretStore webhookSecretStore;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void oneUnreadableLogLeavesTheRestOfTheCatalog() {
        McpServerVersionService service = new McpServerVersionService(repository, serverService, textStoreService,
                objectMapper, false, mock(CheckpointVersionService.class), mock(ToolPolicyService.class),
                mock(GuardrailPolicyService.class), webhookSecretStore);
        UserFixtures.setAuthentication(UserFixtures.createUser("mcp-catalog-requester"), UserFixtures.OPERATOR_ROLES);
        Long healthy = service.requestRegister(request("com.example/doc-search", "https://mcp.example.internal/a")).id();
        Long broken = service.requestRegister(request("com.example/wiki-search", "https://mcp.example.internal/b")).id();
        String cutOff = "[{\"revision\":1,\"kind\":\"REGISTER\",\"stat";
        textStoreService.write(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(broken),
                McpServerVersionService.LOG_FIELD, cutOff);

        assertThat(service.catalog().servers()).extracting(ServerView::id).contains(healthy, broken);

        assertThatThrownBy(() -> service.requestUpdate(broken,
                request("com.example/wiki-search", "https://mcp.example.internal/c")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(textStoreService.read(TextStoreEntityType.MCP_SERVER_VERSION, String.valueOf(broken),
                McpServerVersionService.LOG_FIELD)).isEqualTo(cutOff);
    }

    private static Request request(String name, String endpoint) {
        String serverJson = McpServerJson.generate(name, "1.0.0", "사내 검색", endpoint);
        return new Request(serverJson, null, null, null, null, null, null, null, null, null, null, null);
    }
}
