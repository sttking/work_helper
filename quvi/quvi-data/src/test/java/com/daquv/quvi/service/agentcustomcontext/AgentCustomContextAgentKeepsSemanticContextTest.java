package com.daquv.quvi.service.agentcustomcontext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;

/**
 * Rule: ACC-C6 — turning a memory on from the Agent screen does not turn off a Semantic Context memory, which the
 * Semantic Layer screen alone switches.
 */
class AgentCustomContextAgentKeepsSemanticContextTest {

    private static final Long VERSION = 7L;

    private final AgentCustomContextRepository repository = mock(AgentCustomContextRepository.class);
    private final CustomContextScopes scopes = mock(CustomContextScopes.class);
    private AgentCustomContextService service;

    @BeforeEach
    void setUp() {
        service = new AgentCustomContextService(repository, mock(TextStoreService.class), mock(SettingService.class), mock(ContextVersionResolver.class), mock(VersionWriteGuard.class),
                scopes, mock(SemanticNamespace.class),
                mock(ObjectProvider.class));
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void turningOnAMemoryThatWouldTurnOffASemanticContextIsRefused() {
        AgentCustomContext agentMemory = memory(1L, "말투", AgentCustomContextStatus.DEACTIVE);
        AgentCustomContext semanticContext = memory(2L, "도메인 설명", AgentCustomContextStatus.ACTIVE);
        stub(agentMemory, semanticContext, EnumSet.of(NodeType.SCHEMA_LINKING),
                EnumSet.of(NodeType.SQL_AGENT, NodeType.SCHEMA_LINKING));

        assertThatThrownBy(() -> service.setActive(1L, true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("도메인 설명");
        assertThat(semanticContext.isActive()).isTrue();
        assertThat(agentMemory.isActive()).isFalse();
    }

    @Test
    void turningOnAMemoryThatOnlyTurnsOffAnotherAgentMemoryStillWorks() {
        AgentCustomContext agentMemory = memory(1L, "말투", AgentCustomContextStatus.DEACTIVE);
        AgentCustomContext other = memory(2L, "표기", AgentCustomContextStatus.ACTIVE);
        stub(agentMemory, other, EnumSet.of(NodeType.SCHEMA_LINKING),
                EnumSet.of(NodeType.SCHEMA_LINKING));

        assertThat(service.setActive(1L, true)).containsExactly("표기");
        assertThat(agentMemory.isActive()).isTrue();
        assertThat(other.isActive()).isFalse();
    }

    private void stub(AgentCustomContext chosen, AgentCustomContext rival, EnumSet<NodeType> chosenNodes,
                      EnumSet<NodeType> rivalNodes) {
        CustomContextScope chosenScope = new CustomContextScope(EnumSet.of(AgentType.NL2SQL), chosenNodes);
        CustomContextScope rivalScope = new CustomContextScope(EnumSet.of(AgentType.NL2SQL), rivalNodes);
        when(repository.findById(chosen.getId())).thenReturn(Optional.of(chosen));
        when(repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(VERSION, AgentCustomContextOwnerType.UNIVERSE))
                .thenReturn(List.of(chosen, rival));
        when(scopes.of(chosen)).thenReturn(chosenScope);
        when(scopes.of(rival)).thenReturn(rivalScope);
        when(scopes.byId(any())).thenReturn(Map.of(rival.getId(), rivalScope));
    }

    private static AgentCustomContext memory(Long id, String title, AgentCustomContextStatus status) {
        return AgentCustomContext.builder().id(id)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).versionId(VERSION)
                .kind(AgentCustomContextKind.MEMORY).title(title).status(status).priority(0).build();
    }
}
