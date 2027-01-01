package com.daquv.quviagent.runtime.tool.context;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits.Visible;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/** quvi-data 의 {@code GetContext} 에서 memory·skill 만 — {@link ListContextsTool} 이 내는 항목에 본문을 얹는다. */
public final class GetContextTool implements ToolHandler {

    public static final String NAME = "GetContext";

    private final OrchestratorContextEdits edits;
    private final String person;
    private final Long universeId;

    public GetContextTool(OrchestratorContextEdits edits, String person) {
        this(edits, person, null);
    }

    public GetContextTool(OrchestratorContextEdits edits, String person, Long universeId) {
        this.edits = edits;
        this.person = person;
        this.universeId = universeId;
    }

    static Map<String, Object> ownerProperty() {
        return Map.of("type", "string", "enum", List.of(CustomContextLookup.ORGANIZATION, CustomContextLookup.GROUP,
                CustomContextLookup.PERSON), "description", "The item's owner from ListContexts, needed only when more "
                + "than one owner has an item of this name");
    }

    static Map<String, Object> groupProperty() {
        return Map.of("type", "string", "description", "The item's group from ListContexts, needed only when two "
                + "Groups have an item of this name");
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("type", ListContextsTool.typeProperty());
        properties.put("name", Map.of("type", "string", "description", "The name of a ListContexts item"));
        properties.put("owner", ownerProperty());
        properties.put("group", groupProperty());
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("type", "name"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Reads one Memory or Skill in full, to show it or before editing it — to load a Skill into "
                        + "your own work, use Skill instead. Returns name, owner, group (for a Group's item), kind, when "
                        + "(a Skill's application condition) and content (the body). Only items ListContexts lists can "
                        + "be read")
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
        String name = CustomContextLookup.text(arguments, "name");
        if (name == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required");
        }
        CustomContextLookup.Result found = CustomContextLookup.find(edits.visible(person, universeId), type, name,
                CustomContextLookup.text(arguments, "owner"), CustomContextLookup.text(arguments, "group"));
        if (found.error() != null) {
            return found.error();
        }
        Visible item = found.item();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", CustomContextLookup.typeOf(item));
        data.putAll(CustomContextLookup.toItem(item));
        data.put("content", item.body());
        return ToolResponse.success(data);
    }
}
