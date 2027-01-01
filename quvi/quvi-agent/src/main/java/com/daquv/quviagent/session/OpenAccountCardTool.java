package com.daquv.quviagent.session;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * 사람이 직접 해야 하는 자기 일(계정·브라우저 알림 등)의 카드를 대화에 세운다. 아무것도 읽거나 쓰지 않는다 — 화면이 이 호출을 보고 카드를
 * 그리고, 카드는 그 브라우저의 로그인 세션으로 계정 API 를 부른다. 그래서 계정은 여전히 로그인 세션에서만 바뀌고 비밀은 agent 를 거치지 않는다.
 */
final class OpenAccountCardTool implements ToolHandler {

    static final String NAME = "OpenAccountCard";
    static final String ARG_ITEM = "item";
    static final List<String> ITEMS = List.of("name", "password", "second-factor", "default-universe",
            "connected-clients", "notifications", "mcp-connection", "update-history");

    private final BooleanSupplier noUpdates;

    OpenAccountCardTool(BooleanSupplier noUpdates) {
        this.noUpdates = noUpdates;
    }

    static ToolDefinition definition() {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "string");
        item.put("enum", ITEMS);
        item.put("description", "name: their display name. password: change their password. second-factor: turn "
                + "their second factor on or off, or get new recovery codes. default-universe: the Universe a new "
                + "conversation stands in. connected-clients: see and disconnect the apps and AI tools they let in. "
                + "notifications: turn this browser's notifications on or off. mcp-connection: the address and setup "
                + "guide for connecting an external AI tool over MCP. update-history: what changed lately, as the "
                + "operators announced it");
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of(ARG_ITEM));
        schema.put("properties", Map.of(ARG_ITEM, item));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Puts a card in this conversation where the signed-in person does something of their own "
                        + "that only they can do, in their browser. Use it when they ask to change their name, password "
                        + "or second factor, choose their default Universe, see or disconnect connected apps, turn "
                        + "browser notifications on or off, connect an external AI tool, or read the update history. "
                        + "It changes nothing and returns nothing about their account, and you are not told what they "
                        + "do on the card. Never ask for a password, a code or a recovery code in the conversation")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Object item = arguments == null ? null : arguments.get(ARG_ITEM);
        if (item == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'item' is required: " + String.join(", ", ITEMS));
        }
        if (!(item instanceof String s) || !ITEMS.contains(s)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'item' is one of " + String.join(", ", ITEMS));
        }
        if ("update-history".equals(s) && noUpdates.getAsBoolean()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "Announcements are turned off for this account, the update history with them.");
        }
        return ToolResponse.success(Map.of(ARG_ITEM, s, "message",
                "The card is in the conversation. The person finishes it there; you are not told the outcome."));
    }
}
