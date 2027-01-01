package com.daquv.quvi.service.mcp;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.Request;
import com.daquv.quvi.service.mcp.webhook.WebhookSecretStore;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — Resources Version 에 남는 MCP Server 의 모습은 server.json 의 접속 주소(endpoint)를 싣는다.
 * MCP Server 를 지우면 MCP Server Version 이력도 함께 지워지므로, 지운 뒤 "그 시점에 어느 바깥 서버가 걸려 있었나" 는
 * 이 모습만 답할 수 있고, 이름·version 이 같은 채 주소만 바뀐 변경도 이 모습에서 갈라 보인다.
 */
class McpServerVersionStateTest extends BaseIntegrationTest {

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
    @SuppressWarnings("unchecked")
    void recordedShapeCarriesTheEndpoint() {
        CheckpointVersionService versions = mock(CheckpointVersionService.class);
        McpServerVersionService service = new McpServerVersionService(repository, serverService, textStoreService,
                objectMapper, false, versions, mock(ToolPolicyService.class),
                mock(GuardrailPolicyService.class), webhookSecretStore);
        UserFixtures.setAuthentication(UserFixtures.createUser("mcp-state-requester"), UserFixtures.OPERATOR_ROLES);

        service.requestRegister(request("https://mcp.example.internal/v1"));

        ArgumentCaptor<Map<String, Object>> after = ArgumentCaptor.forClass(Map.class);
        verify(versions, atLeastOnce()).record(any(), any(), after.capture(), eq(Set.of()), any(), any());
        assertThat(after.getValue()).containsEntry("endpoint", "https://mcp.example.internal/v1");
    }

    private static Request request(String endpoint) {
        String serverJson = McpServerJson.generate("com.example/doc-search", "1.0.0", "사내 문서 검색", endpoint);
        return new Request(serverJson, null, null, null, null, null, null, null, null, null, null, null);
    }
}
