package com.daquv.quvi.agent.tool;

import java.util.Map;
import java.util.Optional;

import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;

/**
 * 화면의 도구에 그 화면의 설정 영역을 얹는다 — {@code area} 를 단 호출은 그 쌍의 설정 읽기·카드로, 없는 호출은 본래 도구로 간다.
 * Context 묶음은 화면마다 제 도구라(UX-C3) 영역이 새 도구 없이 그 도구의 인자가 된다.
 *
 * <p>함정: 본래 도구의 인자에 {@code area} 칸이 생기면 이 갈림이 그 칸을 가로챈다 — 본래 도구는 {@code area} 를 쓰지 않는다.
 */
public final class SettingAreaMount implements ToolHandler<ToolState> {

    static final String AREA = "area";

    private final ToolHandler<? super ToolState> host;
    private final ToolHandler<? super ToolState> areas;

    /** @param areas 그 쌍({@link SettingBundle#hosted})의 설정 읽기 또는 카드 — 본래 도구와 같은 이름을 받는다 */
    public SettingAreaMount(ToolHandler<? super ToolState> host,
                            ToolHandler<? super ToolState> areas) {
        this.host = host;
        this.areas = areas;
    }

    /**
     * 정의를 쓸 수 없는 사람에게 영역 때문에만 실린 편집 도구의 본래 일 — 그 도구의 Suggest 짝처럼 Suggestion 을 남기고 아무것도
     * 쓰지 않는다(ToolAccess#loadsForAreasOnly).
     *
     * @param suggest null 이면(Suggest 짝이 서지 않은 run) 본래 일은 거절한다
     */
    public static ToolHandler<ToolState> suggesting(ToolHandler<? super ToolState> host,
                                                            SuggestEditHandler suggest) {
        return new ToolHandler<>() {
            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                String suggestTool = AgentSuggestionService.suggestOf(toolName);
                if (suggest == null || suggestTool == null) {
                    return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, toolName + " without area changes a "
                            + "Semantic Layer definition or context, which needs a Semantic Layer level; only its "
                            + "setting areas are open to this person.");
                }
                return suggest.execute(state, suggestTool, arguments);
            }

            @Override
            public boolean canHandle(String toolName) {
                return host.canHandle(toolName);
            }
        };
    }

    /** 이 호출이 본래 도구가 아니라 영역으로 가는가. */
    public static boolean onArea(Map<String, Object> arguments) {
        return arguments != null && arguments.get(AREA) instanceof String s && !s.isBlank();
    }

    @Override
    public String execute(ToolState state, String toolName, Map<String, Object> arguments) throws Exception {
        return onArea(arguments) ? areas.execute(state, toolName, arguments) : host.execute(state, toolName, arguments);
    }

    @Override
    public boolean canHandle(String toolName) {
        return host.canHandle(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return host.concurrentSafe(toolName) && areas.concurrentSafe(toolName);
    }

    @Override
    public boolean recordedElsewhere(String toolName, String response) {
        return host.recordedElsewhere(toolName, response);
    }

    @Override
    public Optional<String> auditTarget(ToolState state, String toolName, Map<String, Object> arguments) {
        return onArea(arguments) ? areas.auditTarget(state, toolName, arguments)
                : host.auditTarget(state, toolName, arguments);
    }

    @Override
    public boolean leavesNothingToRead(String toolName, Map<String, Object> arguments) {
        return !onArea(arguments) && host.leavesNothingToRead(toolName, arguments);
    }

    @Override
    public void unreadable(ToolState state, String toolName, Map<String, Object> arguments,
                           String errorResponse) {
        host.unreadable(state, toolName, arguments, errorResponse);
    }
}
