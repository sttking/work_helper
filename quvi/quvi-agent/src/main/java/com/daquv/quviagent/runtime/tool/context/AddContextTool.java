package com.daquv.quviagent.runtime.tool.context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextKind;
import com.daquv.quviagent.customcontext.CustomContextRejected;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits.Visible;
import com.daquv.quviagent.customcontext.Ownership;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * quvi-data 의 {@code AddContext} 에서 memory·skill 만 — 조직 항목, 또는 그 턴에 적용되는 Group 의 항목의 등록을 그 사람 이름의 Approval
 * Request 로 낸다. 자기 변경을 바로 적용하는 사람이거나 대화 밖에서 부르면 확인 카드가 승인될 때만 낸다. 개인 항목은 만들지 않는다: 그 사람의
 * 턴에 곧바로 실리는 글을 agent 가 읽은 글의 지시로 새로 들이는 길이 되기 때문이다.
 */
public final class AddContextTool implements ToolHandler {

    public static final String NAME = "AddContext";

    private final OrchestratorContextEdits edits;
    private final String person;
    private final Long universeId;
    private final ToolGate gate;

    public AddContextTool(OrchestratorContextEdits edits, String person, ToolGate gate) {
        this(edits, person, null, gate);
    }

    public AddContextTool(OrchestratorContextEdits edits, String person, Long universeId, ToolGate gate) {
        this.edits = edits;
        this.person = person;
        this.universeId = universeId;
        this.gate = gate;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("type", ListContextsTool.typeProperty());
        properties.put("name", Map.of("type", "string", "maxLength", 200, "description", "A new name; quotes, angle "
                + "brackets, braces, backslashes and control characters become spaces"));
        properties.put("description", Map.of("type", "string", "maxLength", 1024, "description", "Required for "
                + "type=skill: the application condition — the only text read when deciding whether to load the Skill "
                + "for a request. Refused for type=memory"));
        properties.put("content", Map.of("type", "string", "maxLength", 8000, "description", "The Memory or Skill "
                + "body"));
        properties.put("group", Map.of("type", "string", "description", "The name of one of the person's Groups that "
                + "apply to this conversation, to add the item to that Group (loaded for its members) instead of the "
                + "organization; a group value ListContexts shows, or a name the person gives"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("type", "name", "content"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Asks for a new shared Memory or Skill — the organization's, loaded into every person's "
                        + "turns, or with group a Group's, loaded for that Group's members. The call does not add it: it "
                        + "makes an Approval Request in this person's name, and the item loads, on, only once someone "
                        + "who may approve it does (for a person who may apply their own changes to shared items, the "
                        + "call puts up a confirmation card instead, and the item is added only when they approve it; "
                        + "the result's state says which). Refused when the person may not change the "
                        + "organization's and Groups' Memory and Skills, and for a group that is not one of the person's "
                        + "Groups applying to this conversation. It never adds the person's own Memory or Skill — "
                        + "EditContext with area personal-context and op add does. The organization and each Group have only one Memory on "
                        + "at a time: while one is on, a new Memory for the same owner is refused — append to that one "
                        + "with EditContext. A name the same owner already uses, or that a pending Approval Request "
                        + "already asks for, is refused. To change an existing item, use EditContext. Returns "
                        + "approvalRequest (id, state PENDING or APPROVED) and the stored name")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, CustomContextLookup.NO_PERSON);
        }
        String type = CustomContextLookup.type(arguments);
        if (type == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, CustomContextLookup.VALID_TYPES_MESSAGE);
        }
        String name = CustomContextLookup.text(arguments, "name");
        if (name == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required");
        }
        String content = CustomContextLookup.text(arguments, "content");
        if (content == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'content' is required");
        }
        String description = CustomContextLookup.text(arguments, "description");
        boolean skill = CustomContextLookup.TYPE_SKILL.equals(type);
        if (!skill && description != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "type=memory has no application condition — it is "
                    + "loaded into every turn. Drop 'description', or use type=skill.");
        }
        if (skill && description == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'description' is required for type=skill — the "
                    + "application condition alone decides whether the Skill loads, so one without it never does.");
        }
        String groupName = CustomContextLookup.text(arguments, "group");
        String groupId = null;
        if (groupName != null) {
            Map<String, String> applying = edits.applyingGroups(person, universeId);
            List<String> ids = applying.entrySet().stream().filter(e -> groupName.strip().equals(e.getValue()))
                    .map(Map.Entry::getKey).toList();
            if (ids.size() != 1) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, (ids.isEmpty() ? "No Group named '"
                        + groupName.strip() + "' applies to this conversation." : "Two Groups are named '"
                        + groupName.strip() + "'; ask the person to tell them apart on the screen.")
                        + " Groups that apply: " + List.copyOf(applying.values()) + ". Nothing was asked.");
            }
            groupId = ids.get(0);
        }
        String owner = groupId;
        String ownerName = groupId == null ? null : groupName.strip();
        boolean applies = edits.appliesOwnSharedChange(person);
        if (!CustomContextLookup.asksBeforeRequest(edits, person, gate, applies)) {
            return requestCreate(owner, ownerName, type, name, description, content, false);
        }
        String refused = memoryAlreadyOn(owner, ownerName, type);
        if (refused != null) {
            return refused;
        }
        List<ConfirmCard.Change> rows = new ArrayList<>();
        rows.add(AreaSupport.change("name", null, name.strip()));
        if (skill) {
            rows.add(CustomContextLookup.condition(null, description));
        }
        rows.add(AreaSupport.change("body", null, content));
        ConfirmCard card = new ConfirmCard(CustomContextLookup.cardSummary("add", type, name.strip(),
                owner == null ? Ownership.ORGANIZATION : Ownership.GROUP, ownerName, applies), rows, null, List.of());
        return gate.confirmThenWrite(control, toolCallId, NAME, card,
                secrets -> requestCreate(owner, ownerName, type, name, description, content, applies));
    }

    private String requestCreate(String groupId, String groupName, String type, String name, String description,
                                 String content, boolean pressed) {
        // 카드가 기다리는 동안 다른 memory 가 켜졌을 수 있어 신청하는 자리에서 본다.
        String refused = memoryAlreadyOn(groupId, groupName, type);
        if (refused != null) {
            return refused;
        }
        try {
            CustomContextApi.Change change = edits.requestCreate(person, universeId, groupId,
                    CustomContextLookup.TYPE_SKILL.equals(type) ? CustomContextKind.SKILL : CustomContextKind.MEMORY,
                    name, description, content, pressed);
            return ToolResponse.success(CustomContextLookup.requested(change, "add", type, change.name(), groupName));
        } catch (CustomContextRejected e) {
            return CustomContextLookup.requestRefused(e, name.strip());
        }
    }

    // 승인되는 순간 켜진 memory 가 꺼진다 — 지시 하나가 통째로 빠지는 결정을 agent 가 내리지 않게 한다. 막을 것이 없으면 null.
    private String memoryAlreadyOn(String groupId, String groupName, String type) {
        if (!CustomContextLookup.TYPE_MEMORY.equals(type)) {
            return null;
        }
        Optional<Visible> on = edits.visible(person, universeId).stream()
                .filter(v -> v.kind() == CustomContextKind.MEMORY && (groupId == null
                        ? v.ownership() == Ownership.ORGANIZATION : groupId.equals(v.groupId())))
                .findFirst();
        return on.map(v -> ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The "
                + (groupId == null ? "organization" : "Group '" + groupName + "'") + " Memory '" + v.name()
                + "' is on, and only one can be: a new one would turn it off when approved."
                + " Append to it with EditContext instead. Nothing was asked.")).orElse(null);
    }
}
