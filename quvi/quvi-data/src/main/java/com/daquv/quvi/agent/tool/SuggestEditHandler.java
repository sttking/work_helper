package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 정의를 쓸 수 없는 사람의 agent 가 편집 도구 자리에 받는 Suggest 도구 — 같은 인자로 Suggestion 을 남기고 아무것도 고치지
 * 않는다. 남긴 사람은 대화하는 그 사람이고, 반영은 Semantic Layer Editor 가 한다.
 * 싣지 않은 Suggest 도구의 이름은 받지 않는다.
 */
public class SuggestEditHandler implements ToolHandler<ToolState> {

    private final AgentSuggestionService suggestionService;
    private final SettingService settingService;
    private final Set<String> exposed = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    /** @param exposedToolNames 이 세션이 싣는 도구 이름 — 그 가운데 Suggest 도구만 받는다 */
    public SuggestEditHandler(AgentSuggestionService suggestionService, SettingService settingService,
                                     Collection<String> exposedToolNames) {
        this.suggestionService = suggestionService;
        this.settingService = settingService;
        exposedToolNames.stream().filter(n -> AgentSuggestionService.editOf(n) != null).forEach(exposed::add);
    }

    @Override
    public boolean canHandle(String toolName) {
        return toolName != null && exposed.contains(toolName.trim());
    }

    @Override
    public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
        if (suggestionService == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "Suggestions are not available here.");
        }
        String acting = state.getActingUserId() != null ? state.getActingUserId() : state.getUserId();
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        Map<String, Object> editArgs = new LinkedHashMap<>(arguments == null ? Map.of() : arguments);
        Object reason = editArgs.remove("reason");
        Object said = editArgs.remove("said");
        // MCP 의 호출에는 원 turn 이 없다 — Eval Case Suggestion 처럼 MCP session 아래에 남긴다.
        boolean viaMcp = state.isViaMcp();
        Suggestion.Source source = viaMcp ? Suggestion.Source.MCP : Suggestion.Source.QUVI_BOT;
        String workflowId = viaMcp ? AgentSuggestionService.mcpWorkflowId(state.getMcpSessionId())
                : state.getWorkflowId();
        try {
            Suggestion s = suggestionService.suggestEdit(new AgentSuggestionService.SuggestionTurn(source,
                            universeId, workflowId, acting,
                            AgentSuggestionService.context(state.getInputQuestion(), List.of())),
                    AgentSuggestionService.editOf(toolName), editArgs,
                    reason == null ? null : String.valueOf(reason), said == null ? null : String.valueOf(said));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("applied", false);
            data.put("id", s.id());
            data.put("message", "Nothing was changed. The Suggestion waits in this Universe's Suggestion queue for a "
                    + "Semantic Layer Editor to apply — tell the person it was proposed, not made.");
            return ToolResponse.success(data);
        } catch (AgentSuggestionService.Refused e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }
}
