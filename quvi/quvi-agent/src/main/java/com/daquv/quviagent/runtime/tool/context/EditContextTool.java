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
 * quvi-data 의 {@code EditContext} 에서 memory·skill 만 — 이름·본문과 skill 의 적용 조건. 그 사람의 것은 확인 카드가 승인될 때만 쓰고(쓰기 직전
 * commit), 조직·Group 의 것은 Approval Request 를
 * 낸다 — 자기 변경을 바로 적용하는 사람이거나 대화 밖에서 부르면 그것도 확인 카드가 승인될 때만이다. 켜짐 여부는 사람이 화면에서 정한다.
 */
public final class EditContextTool implements ToolHandler {

    public static final String NAME = "EditContext";

    private final OrchestratorContextEdits edits;
    private final String person;
    private final Long universeId;
    private final ToolGate gate;

    public EditContextTool(OrchestratorContextEdits edits, String person, ToolGate gate) {
        this(edits, person, null, gate);
    }

    /** @param universeId 대화가 선 Universe — 적용되는 Group 을 가른다. null 이면 어느 Universe 에도 서지 않았다 */
    public EditContextTool(OrchestratorContextEdits edits, String person, Long universeId, ToolGate gate) {
        this.edits = edits;
        this.person = person;
        this.universeId = universeId;
        this.gate = gate;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("type", ListContextsTool.typeProperty());
        properties.put("name", Map.of("type", "string", "description", "The item's current name, from ListContexts or "
                + "GetContext"));
        properties.put("owner", GetContextTool.ownerProperty());
        properties.put("group", GetContextTool.groupProperty());
        properties.put("content", Map.of("type", "string", "maxLength", 8000, "description", "The full new body; at "
                + "most 8000 characters for an organization or Group item, 2000 for the person's own"));
        properties.put("description", Map.of("type", "string", "maxLength", 1024, "description", "type=skill only: "
                + "the new application condition — the only text read when deciding whether to load the Skill for a "
                + "request. Refused for type=memory"));
        properties.put("newName", Map.of("type", "string", "maxLength", 200, "description", "Refused if the same owner "
                + "already has an item with this name, or if a Skill would take a Product skill's name"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("type", "name"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Changes the body, application condition or name of a Memory or Skill ListContexts lists — "
                        + "read it with GetContext first; content replaces the whole body, and what you omit keeps its "
                        + "value; a call with nothing to change is refused with NO_OP_EDIT. The person's own item (owner "
                        + "person) loads into their turns at once, so it is written only when the person approves the "
                        + "confirmation card this call puts up: the call waits for that decision and returns whether it "
                        + "was written (CONFIRMATION_REJECTED: they declined, nothing changed — do not call again unless "
                        + "they ask), and a commit of their own items is taken just before, so they can restore it. An "
                        + "organization item (owner organization) or a Group's item (owner group) is not changed by the "
                        + "call: it makes an Approval Request in the person's name, and the change loads only once "
                        + "someone who may approve it does (for a person who may apply their own changes to shared "
                        + "items, the call puts up a confirmation card instead, and the change is applied only when "
                        + "they approve it); refused when the person may not change the organization's and Groups' Memory "
                        + "and Skills. In a turn no person is "
                        + "present for, nothing is written. Turning an item on or off, and changing one that is off "
                        + "or does not load here, is area personal-context (or people-context for another person's). Delete with "
                        + "DeleteContext. Refer to the item afterwards by the name the response returns")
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
        CustomContextLookup.Result found = CustomContextLookup.find(edits.visible(person, universeId), type, name,
                CustomContextLookup.text(arguments, "owner"), CustomContextLookup.text(arguments, "group"));
        if (found.error() != null) {
            return found.error();
        }
        Visible item = found.item();

        boolean skill = item.kind() == CustomContextKind.SKILL;
        String content = CustomContextLookup.text(arguments, "content");
        String description = CustomContextLookup.text(arguments, "description");
        String newNameArg = CustomContextLookup.text(arguments, "newName");
        String newName = newNameArg == null ? null : newNameArg.strip();
        if (description != null && !skill) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A Memory has no application condition — it is "
                    + "loaded into every turn. Drop 'description'.");
        }
        // 지금 이름과 같은 newName 도 고칠 값을 실은 호출이다 — 아래 no-op 으로 보내 저장본을 echo 한다.
        if (content == null && description == null && newName == null) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "Nothing to change. For type=memory pass 'content' or "
                    + "'newName'; for type=skill pass 'content', 'description' (application condition), 'newName', or "
                    + "any of them together.");
        }
        boolean contentChanged = content != null && !content.equals(item.body());
        boolean descriptionChanged = description != null && !description.strip().equals(item.description());
        boolean renaming = newName != null && !newName.equals(item.name());
        if (!contentChanged && !descriptionChanged && !renaming) {
            return noOp(item);
        }

        // 넘기지 않은 쪽은 지금 값을 그대로 다시 쓴다.
        String body = content != null ? content : item.body();
        String condition = description != null ? description.strip() : item.description();
        String rename = renaming ? newName : null;
        boolean shared = item.ownership() != Ownership.PERSON;
        boolean applies = shared && edits.appliesOwnSharedChange(person);
        if (shared && !CustomContextLookup.asksBeforeRequest(edits, person, gate, applies)) {
            return requestEdit(item, type, rename, condition, body, false);
        }

        List<ConfirmCard.Change> rows = new ArrayList<>();
        if (renaming) {
            rows.add(AreaSupport.change("name", item.name(), newName));
        }
        if (descriptionChanged) {
            rows.add(CustomContextLookup.condition(item.description(), condition));
        }
        if (contentChanged) {
            rows.add(AreaSupport.change("body", item.body(), body));
        }
        ConfirmCard card = new ConfirmCard(CustomContextLookup.cardSummary("change", type, item.name(), item.ownership(),
                item.groupName(), applies), rows, null, List.of());
        if (shared) {
            return gate.confirmThenWrite(control, toolCallId, NAME, card,
                    secrets -> requestEdit(item, type, rename, condition, body, applies));
        }
        List<String> what = new ArrayList<>();
        if (renaming) {
            what.add("name (now '" + newName + "')");
        }
        if (contentChanged) {
            what.add("body");
        }
        if (descriptionChanged) {
            what.add("application condition");
        }
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            try {
                Optional<CustomContextApi.Commit> taken = edits.editOwn(person, item.id(), rename, condition, body);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("message", capitalized(type) + " (name=" + item.name() + ", owner=person) "
                        + String.join(", ", what) + " updated" + CustomContextLookup.personalCommitNote(taken));
                data.put("name", rename != null ? rename : item.name());
                return ToolResponse.success(data);
            } catch (CustomContextRejected e) {
                return CustomContextLookup.refused(e, item.name());
            }
        });
    }

    private String requestEdit(Visible item, String type, String rename, String condition, String body,
                               boolean pressed) {
        try {
            CustomContextApi.Change change = edits.requestEdit(person, universeId, item, rename, condition, body,
                    pressed);
            return ToolResponse.success(CustomContextLookup.requested(change, "change", type, item.name(),
                    item.groupName()));
        } catch (CustomContextRejected e) {
            return CustomContextLookup.requestRefused(e, item.name());
        }
    }

    // 저장본과 같은 제출은 쓰지 않고 거부하며 지금 값을 echo 한다 — 성공이라 답하면 agent 는 진척이 없는 줄 모르고 같은 호출을 되풀이한다.
    private static String noOp(Visible item) {
        StringBuilder message = new StringBuilder("No change applied — the submitted values already match the saved ")
                .append(CustomContextLookup.typeOf(item)).append(" (nothing was written). If the text you intend to "
                        + "add/remove is not present below, you are likely editing a different item. If it is already "
                        + "correct, do NOT re-submit the same edit — investigate elsewhere.");
        Map<String, String> current = new LinkedHashMap<>();
        current.put("name", item.name());
        if (item.kind() == CustomContextKind.SKILL) {
            current.put("description (application condition)", item.description());
        }
        current.put("content", item.body());
        current.forEach((label, value) -> message.append("\n--- current ").append(label).append(" ---\n")
                .append(value == null ? "" : value));
        return ToolResponse.error(ToolResponse.NO_OP_EDIT, message.toString());
    }

    static String capitalized(String type) {
        return Character.toUpperCase(type.charAt(0)) + type.substring(1);
    }
}
