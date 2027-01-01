package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;

/**
 * agent 의 도구가 서는 Universe — 범위는 그 대화의 사용자 것이다. 모든 도구가 여기서만 해소하고 여기서만 거절해서,
 * 같은 설정 누락에 도구마다 다른 답이 나가지 않게 한다.
 */
final class UniverseScope {

    private UniverseScope() {
    }

    /** @return 대화에 사용자가 없거나 그 사람에게 Universe 가 정해지지 않았으면 null */
    static Long universeIdOf(ToolState state, SettingService settingService) {
        return state.getUserId() == null ? null : settingService.universeIdOf(state.getUserId());
    }

    /** {@link #universeIdOf} 가 null 을 낸 까닭 — tool 응답 envelope 없이 문장만. */
    static String reason(ToolState state) {
        return state.getUserId() == null ? "userId is not set in AgentState" : "No Universe is set for this user.";
    }

    /** {@link #universeIdOf} 가 null 일 때 도구가 돌려주는 응답. */
    static String notConfigured(ToolState state) {
        return ToolResponse.error(ToolResponse.NOT_CONFIGURED, reason(state));
    }

    /** Issue 도구의 행위자 — 기록되는 사람은 실제로 대화하는 사람이다. @return Universe 가 정해지지 않았으면 null */
    static IssueService.Actor actor(ToolState state, SettingService settingService) {
        Long universeId = universeIdOf(state, settingService);
        if (universeId == null) {
            return null;
        }
        String acting = state.getActingUserId() != null ? state.getActingUserId() : state.getUserId();
        return new IssueService.Actor(acting, universeId, true);
    }
}
