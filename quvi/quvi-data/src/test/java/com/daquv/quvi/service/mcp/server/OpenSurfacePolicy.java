package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 모든 도구를 여는 표면 관문을 내는 Tool Policy — AskData 답이 가리킬 도구를 재는 test 가 쓴다. */
final class OpenSurfacePolicy {

    private OpenSurfacePolicy() {
    }

    static ToolPolicyService allowAll() {
        return withGate(ToolCallGate.ALLOW_ALL);
    }

    static ToolPolicyService withGate(ToolCallGate gate) {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.forSurface(anyString())).thenReturn(gate);
        return policies;
    }
}
