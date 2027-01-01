package com.daquv.quvi.controller;

import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextCreateRequest;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 운영자 등록 창구에서 대상 agent 를 안 적은 것(null)은 NL2SQL 이고, 빈 집합은 NL2SQL 로 접히지
 * 않고 거부된다.
 *
 * Rule: ACC-I7b
 */
class UniverseCustomContextRegistrationTargetsTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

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
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        versionId = versionService.createBranchForUniverse(universeId, "reg-" + suffix(), "reg", "tester")
                .getVersionId();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anEmptyTargetAgentSetIsRejected() {
        assertThatThrownBy(() -> controller.createCustomContext(versionId, request(Set.of())))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getExceptionMessage())
                .isEqualTo(ExceptionMessage.INVALID_INPUT);
    }

    @Test
    void anUnspecifiedTargetAgentSetIsNl2sql() {
        AgentCustomContext created = controller.createCustomContext(versionId, request(null)).getBody().getData().saved();

        assertThat(created.getAgentTypes()).containsExactly(AgentType.NL2SQL);
    }

    private static UniverseCustomContextCreateRequest request(Set<AgentType> agentTypes) {
        return new UniverseCustomContextCreateRequest(AgentCustomContextKind.MEMORY, "등록_" + suffix(), null, "본문",
                null, agentTypes, EnumSet.of(NodeType.SCHEMA_LINKING));
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
