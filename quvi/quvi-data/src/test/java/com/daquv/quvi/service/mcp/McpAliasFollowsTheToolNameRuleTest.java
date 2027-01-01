package com.daquv.quvi.service.mcp;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.exception.BusinessException;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — MCP Server 의 Alias 는 LLM provider 가 받는 tool 이름 규칙 안에 선다. 사람이 쓴 Alias 의 공백·점·한글·긴
 * 이름·{@code __} 는 저장 전에 거절되고, 만들어 준 Alias 도 그 규칙을 지킨다 — 어기면 그 서버의 도구를 단 node 의 모든 모델 호출이
 * provider 에서 400 으로 깨졌다.
 */
class McpAliasFollowsTheToolNameRuleTest extends BaseIntegrationTest {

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
    void aTypedAliasOutsideTheRuleIsRefused() {
        McpServerVersionService service = new McpServerVersionService(repository, serverService, textStoreService,
                objectMapper, false, mock(CheckpointVersionService.class), mock(ToolPolicyService.class),
                mock(GuardrailPolicyService.class), webhookSecretStore);
        UserFixtures.setAuthentication(UserFixtures.createUser("alias-requester"), UserFixtures.OPERATOR_ROLES);

        for (String alias : new String[] {"doc search", "doc.search", "문서검색", "a__b", "x".repeat(33)}) {
            assertThatThrownBy(() -> service.requestRegister(withAlias(alias))).as(alias)
                    .isInstanceOf(BusinessException.class).hasMessageContaining("Alias");
        }
    }

    @Test
    void aDerivedAliasFollowsTheRule() {
        for (String name : new String[] {"com.example/doc__search", "com.example/__", "com.example/" + "y".repeat(80),
                "com.example/사내 검색"}) {
            String alias = McpServerVersionService.aliasFrom(name);
            assertThat(alias).as(name).doesNotContain("__").hasSizeLessThanOrEqualTo(McpToolRegistry.MAX_ALIAS_LENGTH)
                    .matches("[A-Za-z0-9_-]+");
        }
    }

    private static Request withAlias(String alias) {
        String serverJson = McpServerJson.generate("com.example/doc-search", "1.0.0", "사내 문서 검색",
                "https://mcp.example.internal/v1");
        return new Request(serverJson, null, null, null, null, alias, null, null, null, null, null, null);
    }
}
