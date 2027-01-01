package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP 표면이 내는 custom context 는 연결한 사람의 Universe 에서 읽는다. 요청에 신원이 서지 않은
 * 자리(2-layer initialize)에서도 같은 사람이면 같은 version 의 memory 를 받는다.
 */
class McpCustomContextUniverseVersionTest {

    @Test
    void theUniversesMainIsRead_evenWithNoIdentityOnTheRequest() {
        AgentCustomContextResolver resolver = mock(AgentCustomContextResolver.class);
        SettingService settings = mock(SettingService.class);
        ContextVersionResolver versions = mock(ContextVersionResolver.class);
        when(settings.universeIdOf("kim")).thenReturn(7L);
        when(versions.mainOf(7L)).thenReturn(70L);

        new McpCustomContext(resolver, settings, versions, mock(UserRoleService.class),
                mock(UniverseService.class), mock(DeploymentLicense.class),
                mock(SlVersionService.class)).resolve("kim", McpSurface.BOT);

        verify(resolver).resolveInto(any(), eq(70L), eq(AgentType.NL2SQL));
    }
}
