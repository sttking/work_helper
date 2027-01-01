package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.agentcustomcontext.CustomMemory;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — what the data MCP serves as custom context is the Semantic Context and nothing else: an item placed
 * at another node is left out, and the one door adds no custom context of an operator agent beside
 * the operator tools' guide.
 *
 * Rule: MSF-IC1
 */
class McpCustomContextIsSemanticContextOnlyTest {

    private final AgentCustomContextResolver resolver = mock(AgentCustomContextResolver.class);
    private final UserRoleService roles = mock(UserRoleService.class);
    private final McpCustomContext context = new McpCustomContext(resolver, mock(SettingService.class),
            mock(ContextVersionResolver.class), roles, mock(UniverseService.class), mock(DeploymentLicense.class),
                mock(SlVersionService.class));

    private void resolverFinds() {
        doAnswer(inv -> {
            AgentDomainState state = inv.getArgument(0);
            Set<NodeType> sqlAgent = Set.of(NodeType.SQL_AGENT);
            state.setCustomMemories(List.of(
                    new CustomMemory("org", "ORG-RULE", sqlAgent),
                    new CustomMemory("elsewhere", "OTHER-RULE", Set.of(NodeType.SCHEMA_LINKING))));
            state.setSkills(List.of(
                    new Skill("Org skill", "when", "ORG-STEPS", AgentCustomContextOwnerType.UNIVERSE, sqlAgent),
                    new Skill("Other skill", "when", "OTHER-STEPS", AgentCustomContextOwnerType.UNIVERSE,
                            Set.of(NodeType.SCHEMA_LINKING))));
            return null;
        }).when(resolver).resolveInto(any(), any(), any());
    }

    @Test
    void anItemPlacedAtAnotherNodeIsNotServed_onTheDataSurfaceOrOnABranchConnection() {
        resolverFinds();
        McpSession onABranch = new McpSession("s1", McpSurface.DATA, "user1", 1L, 0L);
        onABranch.readBranch(new McpBranchRead.Pin(20L, "fix-sales"));

        for (McpCustomContext.Resolved resolved : List.of(context.resolve("user1", McpSurface.DATA),
                context.resolve("user1", McpSurface.DATA, onABranch))) {
            assertThat(resolved.memory()).contains("ORG-RULE").doesNotContain("OTHER-RULE");
            assertThat(resolved.skills()).extracting(McpCustomContext.SkillFile::content)
                    .anyMatch(c -> c.contains("ORG-STEPS")).noneMatch(c -> c.contains("OTHER-STEPS"));
        }
        assertThat(context.instructionsOf(McpSurface.DATA, "user1")).contains("ORG-RULE").doesNotContain("OTHER-RULE");
    }

    @Test
    void theOneDoorAsksNoOperatorAgentForItsCustomContext() {
        resolverFinds();
        when(roles.rolesOfUserId("user1")).thenReturn(QuviRole.expand(Set.of(QuviRole.SL_EDITOR)));

        McpCustomContext.Resolved resolved = context.resolve("user1", McpSurface.ONE);

        verify(resolver, never()).resolveInto(any(), any(), eq(AgentType.BOT));
        assertThat(resolved.skills()).extracting(McpCustomContext.SkillFile::name).contains(McpServer.QUVIBOT_SKILL);
        assertThat(resolved.skills()).extracting(McpCustomContext.SkillFile::content)
                .noneMatch(c -> c.contains("OTHER-RULE") || c.contains("OTHER-STEPS"));
    }
}
