package com.daquv.quviagent.runtime.tool.context;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextRejected;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits.Visible;
import com.daquv.quviagent.customcontext.Ownership;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.words.Words;

/** quvi-data 의 {@code DeleteContext} 에서 memory·skill 만 — 쓰는 길은 {@link EditContextTool} 과 같다. */
public final class DeleteContextTool implements ToolHandler {

    public static final String NAME = "DeleteContext";

    private final OrchestratorContextEdits edits;
    private final String person;
    private final Long universeId;
    private final ToolGate gate;

    public DeleteContextTool(OrchestratorContextEdits edits, String person, ToolGate gate) {
        this(edits, person, null, gate);
    }

    public DeleteContextTool(OrchestratorContextEdits edits, String person, Long universeId, ToolGate gate) {
        this.edits = edits;
        this.person = person;
        this.universeId = universeId;
        this.gate = gate;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("type", ListContextsTool.typeProperty());
        properties.put("name", Map.of("type", "string", "description", "The item's name, from ListContexts or "
                + "GetContext"));
        properties.put("owner", GetContextTool.ownerProperty());
        properties.put("group", GetContextTool.groupProperty());
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("type", "name"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Deletes a Memory or Skill ListContexts lists. The person's own item (owner person) is "
                        + "deleted only when the person approves the confirmation card this call puts up — the call "
                        + "waits for the decision and returns whether it was deleted — after a commit of their own items "
                        + "is taken, so they can restore it. An organization item (owner organization) or a Group's item "
                        + "(owner group) is not deleted by the call: it makes an Approval Request in the person's name, "
                        + "and the item leaves turns only once someone who may approve it does (for a person who may "
                        + "apply their own changes to shared items, the call puts up a confirmation card instead, and "
                        + "the item is deleted only when they approve it); refused when the person may not change the "
                        + "organization's and Groups' Memory and Skills. In a turn no person is present for, nothing is deleted. To change an item's text "
                        + "or name, use EditContext instead")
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
        boolean shared = item.ownership() != Ownership.PERSON;
        boolean applies = shared && edits.appliesOwnSharedChange(person);
        if (shared && !CustomContextLookup.asksBeforeRequest(edits, person, gate, applies)) {
            return requestDelete(item, type, false);
        }

        ConfirmCard card = new ConfirmCard(CustomContextLookup.cardSummary("delete", type, item.name(), item.ownership(),
                item.groupName(), applies),
                List.of(AreaSupport.change("item", item.name(), CardValue.word("deleted"))), null, List.of());
        if (item.body() != null && !item.body().isBlank()) {
            card = card.withSections(List.of(new Entry.Confirmation.Section(Words.say("card.section.deletedBody"), null,
                    item.body())));
        }
        if (shared) {
            return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> requestDelete(item, type, applies));
        }
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            try {
                Optional<CustomContextApi.Commit> taken = edits.deleteOwn(person, item.id());
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("message", EditContextTool.capitalized(type) + " (name=" + item.name() + ", owner=person) "
                        + "deleted" + CustomContextLookup.personalCommitNote(taken));
                return ToolResponse.success(data);
            } catch (CustomContextRejected e) {
                return CustomContextLookup.refused(e, item.name());
            }
        });
    }

    private String requestDelete(Visible item, String type, boolean pressed) {
        try {
            CustomContextApi.Change change = edits.requestDelete(person, universeId, item, pressed);
            return ToolResponse.success(CustomContextLookup.requested(change, "delete", type, item.name(),
                    item.groupName()));
        } catch (CustomContextRejected e) {
            return CustomContextLookup.requestRefused(e, item.name());
        }
    }
}
