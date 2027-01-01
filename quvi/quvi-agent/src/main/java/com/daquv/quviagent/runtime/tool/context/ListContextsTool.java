package com.daquv.quviagent.runtime.tool.context;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * quvi-data 의 {@code ListContexts} 에서 memory·skill 만 — 그 턴을 연 사람에게 보이는 켜진 조직·Group·개인 항목. Group 항목은 그 턴에
 * 적용되는 Group(대화의 Universe 에 닿거나 어느 Universe 에도 닿지 않는 것)의 것뿐이다.
 */
public final class ListContextsTool implements ToolHandler {

    public static final String NAME = "ListContexts";

    private final OrchestratorContextEdits edits;
    private final String person;
    private final Long universeId;

    /** 어느 Universe 에도 서지 않은 대화의 턴. */
    public ListContextsTool(OrchestratorContextEdits edits, String person) {
        this(edits, person, null);
    }

    /**
     * @param person     그 턴을 연 계정 — null 이면 아무것도 보이지 않는다
     * @param universeId 대화가 선 Universe — null 이면 어느 Universe 에도 서지 않았다
     */
    public ListContextsTool(OrchestratorContextEdits edits, String person, Long universeId) {
        this.edits = edits;
        this.person = person;
        this.universeId = universeId;
    }

    static Map<String, Object> typeProperty() {
        return Map.of("type", "string", "enum", List.of(CustomContextLookup.TYPE_MEMORY, CustomContextLookup.TYPE_SKILL),
                "description", "memory = Memory, loaded into every turn; skill = Skill, loaded only when its "
                        + "application condition matches the request");
    }

    public static ToolDefinition definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("type"));
        schema.put("properties", Map.of("type", typeProperty()));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Lists the Memory or the Skills that load into this person's turns, without bodies — read "
                        + "one in full with GetContext. Each item has name, owner (organization = loaded for every "
                        + "person in this deployment; group = shared by the members of the Group named in group, loaded "
                        + "in this conversation because the Group applies to it; person = this person's own) and kind, "
                        + "and a Skill also when (its application condition). Only items that are on are listed — the "
                        + "organization's, those of the person's Groups that apply to this conversation, and this "
                        + "person's own; one that is off is not listed here — "
                        + "area personal-context lists all of the person's own items, off or not loading here too, and changes "
                        + "them. Returns type, "
                        + "items and count")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        String type = CustomContextLookup.type(arguments);
        if (type == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, CustomContextLookup.VALID_TYPES_MESSAGE);
        }
        List<Map<String, Object>> items = edits.visible(person, universeId).stream()
                .filter(v -> CustomContextLookup.kindMatches(type, v)).map(CustomContextLookup::toItem).toList();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", type);
        data.put("items", items);
        data.put("count", items.size());
        return ToolResponse.success(data);
    }
}
