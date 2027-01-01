package com.daquv.quviagent.session;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.words.Words;

/** 이 대화의 머지 차단을 읽고, 대화를 만든 사람의 확인을 거쳐 켜고 끈다 — 확인 없이 바꾸는 길은 없다. */
final class EditMergeBlockTool implements ToolHandler {

    static final String NAME = "EditMergeBlock";
    private static final List<String> OPS = List.of("read", "on", "off");

    private final SessionMergeBlocks blocks;
    private final SessionService sessions;
    private final ToolGate gate;
    private final String sessionId;
    private final String person;

    EditMergeBlockTool(SessionMergeBlocks blocks, SessionService sessions, ToolGate gate, String sessionId,
                       String person) {
        this.blocks = blocks;
        this.sessions = sessions;
        this.gate = gate;
        this.sessionId = sessionId;
        this.person = person;
    }

    static ToolDefinition definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("op"));
        schema.put("properties", Map.of("op", Map.of("type", "string", "enum", OPS, "description",
                "read: whether it is on; on or off: ask the person to switch it")));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Reads or switches this conversation's merge block, off unless turned on. While it is on, "
                        + "the GitHub relay refuses this conversation's gh and git merges and writes to a default "
                        + "branch; opening pull requests still works. Call on or off only when the person asks for it "
                        + "in this conversation. Both put up a confirmation card and change nothing unless the person "
                        + "who made the conversation approves; do not ask in words first. The change holds from the "
                        + "next gh or git call. A relay refusal is not a reason to switch it off: tell the person")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Object op = arguments.get("op");
        if (!(op instanceof String s) || !OPS.contains(s)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op must be one of " + OPS);
        }
        boolean now = blocks.isOn(sessionId);
        if ("read".equals(s)) {
            return ToolResponse.success(Map.of("mergeBlocked", now));
        }
        if (sessions.find(sessionId, person).filter(found -> person.equals(found.ownerId())).isEmpty()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "Only the person who made this conversation switches its merge block. Nothing was changed.");
        }
        boolean on = "on".equals(s);
        if (on == now) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "The merge block is already " + s + ". Nothing was changed.");
        }
        ConfirmCard card = new ConfirmCard(on
                ? List.of(Words.say("card.session.mergeBlockOn"), Words.say("card.session.mergeBlockOn.means"))
                : List.of(Words.say("card.session.mergeBlockOff"), Words.say("card.session.mergeBlockOff.means")),
                List.of(AreaSupport.change("mergeBlocked", now, on)), null, List.of());
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            blocks.set(sessionId, on);
            return ToolResponse.success(Map.of("mergeBlocked", on));
        });
    }
}
