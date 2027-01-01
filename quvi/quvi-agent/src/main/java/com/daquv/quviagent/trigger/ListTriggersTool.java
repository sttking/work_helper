package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/** 이 턴을 연 사람 자신의 Conversation Trigger — 남의 것은 보이지 않는다. 발화는 트리거마다 최근 {@value #LAST_FIRES} 번. */
final class ListTriggersTool implements ToolHandler {

    static final String NAME = "ListTriggers";
    static final int LAST_FIRES = 5;
    static final int LAST_TARGETS = 20;

    private final TriggerService service;
    private final String person;
    private final ZoneId zone;

    ListTriggersTool(TriggerService service, String person, ZoneId zone) {
        this.service = service;
        this.person = person;
        this.zone = zone;
    }

    static ToolDefinition definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of());
        return ToolDefinition.builder()
                .name(NAME)
                .description("Lists this person's own Conversation Triggers — never another person's. A Conversation "
                        + "Trigger opens a new conversation of its owner when its event happens and runs one turn there "
                        + "under the owner's identity, model and permissions: the turn's first message tells it to load "
                        + "the trigger's Skill, then carries the trigger's message and the event. Each item has "
                        + "triggerId, name, source (TURN_ENDED = a person's turn ended, scope mine or universe; "
                        + "SCHEDULE = a 6-field cron read in Asia/Seoul; CALL = an outside system called "
                        + "POST /api/triggers/{triggerId}/fire with the X-Trigger-Key header — only the key's last 4 "
                        + "characters are shown; formerCallPath is the address it had before it was moved from the old "
                        + "Conversation Trigger, and it answers to that too; ONCE = one set time, "
                        + "off once it has run; MCP = an item a registered MCP Server reported, read "
                        + "with the owner's own connection: server, resource and/or tool with toolArguments and "
                        + "pollMinutes, itemsPath, cursorPath, cursorArgument, cursor (the last item handled), "
                        + "lastReadAt, nextReadAt, and readError with readErrorAt when the last read failed — it stays "
                        + "until a read succeeds), eventKeyPath and targetKeyPath when set (events with the same value at "
                        + "targetKeyPath run in one conversation; conversations lists the latest 20 of them), titlePath when set (where the event's item holds the title of its conversation), "
                        + "endPath when set (an item with true there runs no turn and deletes the conversation of its target once nothing waits in it), skill (absent when it has none — its message is "
                        + "then the whole instruction), message, on, disabledReason (why it is off), nextFireAt for "
                        + "SCHEDULE and ONCE, failureCount (failed fires and reads in a row; 5 switch it off) and lastFires — the latest "
                        + "fires with firedAt, status (QUEUED = waits for the running turn of its conversation, or, with retryAt, could not open its conversation for the reason given and is tried again then, STARTED = its turn is "
                        + "running, DONE = its turn ended, or was stopped as reason then says, FAILED, REFUSED = the owner "
                        + "was not allowed, UNKNOWN = the turn never reported an end, or a restart cut it off for good), "
                        + "reason and the conversation "
                        + "(sessionId, workflowId) it opened. Change them with EditTrigger. Returns triggers and count, and "
                        + "movedFromConversationTrigger when this person had Conversation Triggers in the data agent: one item "
                        + "each with outcome MOVED (it became the trigger triggerId) or LEFT (not moved, with the reason; "
                        + "the original stays in the data agent), and settingsNotCarried — settings with no counterpart here")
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
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No person opened this turn.");
        }
        List<QuringTrigger> mine = service.list(person);
        Map<Long, String> messages = service.messages(mine.stream().map(QuringTrigger::getTriggerId).toList());
        List<Map<String, Object>> items = new ArrayList<>();
        for (QuringTrigger t : mine) {
            Map<String, Object> item = view(t, messages.getOrDefault(t.getTriggerId(), ""), zone);
            if (t.getModel() != null) {
                item.put("model", service.modelLabel(t.getModel()));
            }
            List<Map<String, Object>> fires = new ArrayList<>();
            for (QuringTriggerFire f : service.lastFires(t.getTriggerId(), LAST_FIRES)) {
                Map<String, Object> fire = new LinkedHashMap<>();
                fire.put("firedAt", at(f.getFiredAt(), zone));
                fire.put("status", f.getStatus().name());
                fire.put("reason", f.getReason());
                putIfSet(fire, "retryAt", at(f.getRetryAt(), zone));
                if (f.getTargetKey() != null) {
                    fire.put("targetKey", f.getTargetKey());
                }
                fire.put("sessionId", f.getSessionId());
                fire.put("workflowId", f.getWorkflowId());
                fires.add(fire);
            }
            item.put("lastFires", fires);
            if (t.getTargetKeyPath() != null) {
                item.put("conversations", service.targets(t.getTriggerId(), LAST_TARGETS).stream()
                        .map(c -> Map.of("targetKey", c.getTargetKey(), "sessionId", c.getSessionId())).toList());
            }
            items.add(item);
        }
        List<Map<String, Object>> former = new ArrayList<>();
        for (QuringTriggerMove m : service.moves(person)) {
            former.add(formerView(m));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        if (!former.isEmpty()) {
            data.put("movedFromConversationTrigger", former);
        }
        data.put("triggers", items);
        data.put("count", items.size());
        return ToolResponse.success(data);
    }

    // 옛 Conversation Trigger 의 결과 — 옮기지 않은 것과 담지 못한 설정이 여기서 보인다.
    static Map<String, Object> formerView(QuringTriggerMove m) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("formerId", m.getLegacyId());
        item.put("name", m.getLegacyName());
        item.put("outcome", m.getOutcome().name());
        if (m.getTriggerId() != null) {
            item.put("triggerId", String.valueOf(m.getTriggerId()));
        }
        if (m.getReason() != null) {
            item.put("reason", m.getReason());
        }
        if (m.getLeftOut() != null) {
            item.put("settingsNotCarried", m.getLeftOut());
        }
        return item;
    }

    static Map<String, Object> view(QuringTrigger t, String message, ZoneId zone) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("triggerId", String.valueOf(t.getTriggerId()));
        item.put("name", t.getName());
        item.put("source", t.getSourceKind().name());
        item.put("mergeBlocked", t.blocksMerge());
        if (t.getTurnScope() != null) {
            item.put("scope", t.getTurnScope().name().toLowerCase(Locale.ROOT));
        }
        if (t.getCron() != null) {
            item.put("cron", t.getCron());
            item.put("nextFireAt", at(t.getNextFireAt(), TriggerSchedules.ZONE));
        }
        if (t.getSourceKind() == TriggerSourceKind.ONCE) {
            item.put("nextFireAt", at(t.getNextFireAt(), TriggerSchedules.ZONE));
        }
        if (t.getSourceKind() == TriggerSourceKind.CALL) {
            item.put("callPath", "/api/triggers/" + t.getTriggerId() + "/fire");
            item.put("callKeyLast4", t.getCallKeyLast4());
            if (t.getLegacyId() != null) {
                // 옮겨 오기 전의 주소도 같은 key 로 이 트리거를 연다.
                item.put("formerCallPath", "/api/triggers/" + t.getLegacyId() + "/fire");
            }
        }
        McpSettings mcp = t.mcp();
        if (mcp != null) {
            item.put("server", mcp.server());
            putIfSet(item, "resource", mcp.resource());
            putIfSet(item, "tool", mcp.tool());
            putIfSet(item, "toolArguments", mcp.arguments());
            putIfSet(item, "pollMinutes", mcp.pollMinutes());
            item.put("itemsPath", mcp.itemsPath());
            item.put("cursorPath", mcp.cursorPath());
            putIfSet(item, "cursorArgument", mcp.cursorArgument());
            item.put("cursor", t.getCursorValue());
            item.put("lastReadAt", at(t.getLastReadAt(), zone));
            putIfSet(item, "nextReadAt", at(t.getNextFireAt(), zone));
            putIfSet(item, "readError", t.getReadError());
            putIfSet(item, "readErrorAt", at(t.getReadErrorAt(), zone));
        }
        putIfSet(item, "eventKeyPath", t.getEventKeyPath());
        putIfSet(item, "targetKeyPath", t.getTargetKeyPath());
        putIfSet(item, "titlePath", t.getTitlePath());
        putIfSet(item, "endPath", t.getEndPath());
        if (t.getSkill() != null) {
            item.put("skill", t.getSkill());
        }
        item.put("orchestrator", t.getOrchestrator());
        if (t.getModel() != null) {
            item.put("model", t.getModel());
        }
        if (t.getEffort() != null) {
            item.put("effort", t.getEffort());
        }
        item.put("message", message);
        item.put("on", t.on());
        item.put("disabledReason", t.on() ? null : t.getDisabledReason());
        item.put("failureCount", t.failures());
        return item;
    }

    private static void putIfSet(Map<String, Object> item, String field, Object value) {
        if (value != null) {
            item.put(field, value);
        }
    }

    static String at(LocalDateTime utc, ZoneId zone) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime().toString();
    }
}
