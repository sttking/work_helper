package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;

/**
 * Purpose: invariant — the Eval skill reaches an outside agent with the operator MCP tools (the one door, to a
 * person who gets the operator tools, beside the quvibot skill), and only where Eval tools stand (the MCP server is on); no
 * agent inside quvi-data (the agent behind the operator tools, Prospector, the query agent, the Orchestrator) loads it, in any language edition, and the data surface never offers it.
 *
 * Rule: TI-A33, MSF-EV1
 */
class TheEvalSkillGoesToTheOutsideAgentOnlyTest {

    @Test
    void noAgentInsideLoadsIt_inAnyEdition() {
        for (String language : SeedPromptLanguage.SUPPORTED) {
            List<Skill> eval = ProductSkills.mcpOnly(ProductSkills.MCP_ONLY_EVAL_TOOLS, language);
            assertThat(eval).as(language).extracting(Skill::name).containsExactly("Eval");
            for (AgentType type : AgentType.values()) {
                assertThat(ProductSkills.forAgent(type, language)).as("%s %s", language, type)
                        .extracting(Skill::name).doesNotContain("Eval");
            }
        }
    }

    @Test
    void theOneDoorOffersItBesideTheQuvibotSkill_onlyWhereEvalToolsAreOn_toAPersonWhoGetsTheOperatorTools() {
        assertThat(names(context(true, Set.of(QuviRole.SL_EDITOR)).resolve("user1", McpSurface.ONE)))
                .contains(McpServer.QUVIBOT_SKILL, "eval");
        assertThat(names(context(false, Set.of(QuviRole.SL_EDITOR)).resolve("user1", McpSurface.ONE)))
                .doesNotContain("eval");
        assertThat(names(context(true, Set.of()).resolve("user1", McpSurface.ONE)))
                .as("a person who gets data tools only").doesNotContain("eval");
        assertThat(names(context(true, Set.of(QuviRole.SL_EDITOR)).resolve("user1", McpSurface.DATA)))
                .as("the data surface").doesNotContain("eval");
    }

    private static McpCustomContext context(boolean evalTools) {
        return context(evalTools, Set.of(QuviRole.SL_EDITOR));
    }

    private static McpCustomContext context(boolean evalTools, Set<QuviRole> roles) {
        UserRoleService userRoles = mock(UserRoleService.class);
        when(userRoles.rolesOfUserId("user1")).thenReturn(roles);
        McpCustomContext context = new McpCustomContext(mock(AgentCustomContextResolver.class),
                mock(SettingService.class), mock(ContextVersionResolver.class), userRoles,
                mock(UniverseService.class), mock(DeploymentLicense.class),
                mock(SlVersionService.class));
        ReflectionTestUtils.setField(context, "evalTools", evalTools);
        return context;
    }

    private static List<String> names(McpCustomContext.Resolved resolved) {
        return resolved.skills().stream().map(McpCustomContext.SkillFile::name).toList();
    }
}
