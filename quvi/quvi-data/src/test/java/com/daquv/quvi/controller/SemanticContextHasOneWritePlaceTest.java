package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextCreateRequest;
import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextScopeRequest;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;

/**
 * Purpose: invariant — Semantic Context 의 쓰기 자리는 Semantic Layer 화면 하나다. Agent 화면의 운영자 쓰기 창구는 Semantic
 * Context 항목을 고치거나 지우지 못하고, 항목을 SQL_AGENT 에 실리게 만들거나 옮겨 Semantic Context 로 바꾸지도 못한다 — 받으면 그쪽
 * 검사를 건너뛴 둘째 쓰기 자리가 된다.
 *
 * Rule: ACC-C6
 */
class SemanticContextHasOneWritePlaceTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private AgentCustomContextService customContextService;
    @Autowired private SemanticContexts semanticContexts;
    @Autowired private CustomContextScopes customContextScopes;

    private ContextEditController controller;
    private Long versionId;

    @BeforeEach
    void setUp() {
        controller = new ContextEditController(mock(PromptManagementService.class),
                mock(ToolManagementService.class), mock(ResponseFormatManagementService.class), customContextService,
                mock(ContextScopeService.class), mock(ContextVersionResolver.class),
                new SeedOwnership(), mock(NativeToolDefaults.class), mock(UniverseScopeGuard.class),
                mock(ToolTuningService.class), semanticContexts, customContextScopes,
                mock(SavedTextCitationWarnings.class));
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        versionId = versionService.createBranchForUniverse(universeId, "sc-" + suffix(), "sc", "tester")
                .getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void creatingASemanticContextHereIsRefused() {
        assertThatThrownBy(() -> controller.createCustomContext(versionId, request(NodeType.SQL_AGENT)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
    }

    @Test
    void aSemanticContextItemIsNotEditedHere() {
        AgentCustomContext item = customContextService.create(AgentCustomContextKind.MEMORY,
                "의미_" + suffix(), null, "본문", null, versionId, EnumSet.of(AgentType.NL2SQL),
                EnumSet.of(NodeType.SQL_AGENT));

        assertThatThrownBy(() -> controller.updateCustomContext(item.getId(), versionId, Map.of("body", "새 본문")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
        assertThatThrownBy(() -> controller.deleteCustomContext(item.getId(), versionId))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
    }

    @Test
    void movingAnItemOntoSqlAgentHereIsRefused() {
        AgentCustomContext item = controller.createCustomContext(versionId, request(NodeType.SCHEMA_LINKING))
                .getBody().getData().saved();

        assertThatThrownBy(() -> controller.updateCustomContextScope(item.getId(), versionId,
                new UniverseCustomContextScopeRequest(null, EnumSet.of(NodeType.SQL_AGENT))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Semantic Layer");
    }

    private static UniverseCustomContextCreateRequest request(NodeType node) {
        return new UniverseCustomContextCreateRequest(AgentCustomContextKind.MEMORY, "등록_" + suffix(), null, "본문",
                null, null, EnumSet.of(node));
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
