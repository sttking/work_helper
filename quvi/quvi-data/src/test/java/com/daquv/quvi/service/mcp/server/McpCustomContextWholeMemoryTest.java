package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.agentcustomcontext.CustomMemory;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 등록 상한 안에서 쓴 memory 는 밖의 agent 의 {@code instructions} 에 통째로 실린다. 상한까지 쓴
 * Organization memory 도 꼬리가 남는다.
 *
 * Rule: MSF-IC1
 */
class McpCustomContextWholeMemoryTest {

    @Test
    void memoriesAtTheirRegistrationCapsLoadWhole() {
        String universeBody = "u".repeat(AgentCustomContextService.MAX_UNIVERSE_BODY_LENGTH - 4) + "TAIL";
        AgentCustomContextResolver resolver = mock(AgentCustomContextResolver.class);
        doAnswer(inv -> {
            AgentDomainState state = inv.getArgument(0);
            state.setCustomMemories(List.of(
                    new CustomMemory("org", universeBody, null)));
            return null;
        }).when(resolver).resolveInto(any(), any(), any());

        McpCustomContext.Resolved resolved = new McpCustomContext(resolver, mock(SettingService.class),
                mock(ContextVersionResolver.class), mock(UserRoleService.class), mock(UniverseService.class),
                mock(DeploymentLicense.class),
                mock(SlVersionService.class)).resolve("user1", McpSurface.DATA);

        assertThat(resolved.memory()).contains(universeBody);
    }
}
