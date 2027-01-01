package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — on the one door, the Semantic Context (memory in {@code instructions} and skills) is that of the
 * live Branch the connection is pinned to, as the data tools read it; a merged, closed or deleted Branch or one of another
 * Universe gives main's.
 *
 * Rule: MSF-IC1
 */
class McpOneDoorServesThePinnedBranchsContextTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;
    private static final Long MAIN = 7L;
    private static final Long BRANCH = 20L;

    private final SlVersionService slVersions = mock(SlVersionService.class);
    private McpCustomContext context;

    @BeforeEach
    void setUp() {
        AgentCustomContextResolver resolver = mock(AgentCustomContextResolver.class);
        doAnswer(inv -> {
            AgentDomainState state = inv.getArgument(0);
            Long version = inv.getArgument(1);
            Set<NodeType> sqlAgent = Set.of(NodeType.SQL_AGENT);
            state.setCustomMemories(List.of(new CustomMemory("org", "MEMORY-OF-" + version, sqlAgent)));
            state.setSkills(List.of(new Skill("Org skill", "when", "STEPS-OF-" + version,
                    AgentCustomContextOwnerType.UNIVERSE, sqlAgent)));
            return null;
        }).when(resolver).resolveInto(any(), any(), any());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        ContextVersionResolver versions = mock(ContextVersionResolver.class);
        when(versions.mainOf(UNIVERSE)).thenReturn(MAIN);
        when(slVersions.findVersionById(any())).thenReturn(Optional.empty());
        context = new McpCustomContext(resolver, settings, versions, mock(UserRoleService.class),
                mock(UniverseService.class), mock(DeploymentLicense.class), slVersions);
    }

    private void branchIs(Long universe, LayerVersionStatus status) {
        LayerVersion v = mock(LayerVersion.class);
        when(v.getVersionId()).thenReturn(BRANCH);
        when(v.getBranchName()).thenReturn("fix-sales");
        when(v.getUniverseId()).thenReturn(universe);
        when(v.getStatus()).thenReturn(status);
        when(slVersions.findVersionById(BRANCH)).thenReturn(Optional.of(v));
    }

    private void assertServed(Long version) {
        McpSession session = new McpSession("s1", McpSurface.ONE, USER, UNIVERSE, 0L);
        session.pinBranch(BRANCH, "fix-sales", false);

        assertThat(context.instructionsOf(McpSurface.ONE, USER, session)).contains("MEMORY-OF-" + version);
        assertThat(context.resolve(USER, McpSurface.ONE, session).skills())
                .extracting(McpCustomContext.SkillFile::content)
                .filteredOn(c -> c.contains("STEPS-OF-")).singleElement().asString().contains("STEPS-OF-" + version);
    }

    @Test
    void aLiveBranchsContextIsServed() {
        for (LayerVersionStatus live : List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN)) {
            branchIs(UNIVERSE, live);
            assertServed(BRANCH);
        }
    }

    @Test
    void aGonePinOrOneOfAnotherUniverseServesMains() {
        assertServed(MAIN);
        for (LayerVersionStatus gone : List.of(LayerVersionStatus.MERGED, LayerVersionStatus.CLOSED)) {
            branchIs(UNIVERSE, gone);
            assertServed(MAIN);
        }
        branchIs(2L, LayerVersionStatus.ACTIVE);
        assertServed(MAIN);
    }
}
