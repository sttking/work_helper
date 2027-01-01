package com.daquv.quviagent.contract;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * Reads the {@code type}-discriminated unions {@code entry} and {@code event} the way a consumer does: a known {@code type}
 * becomes its record, an unknown one is passed on as the raw JSON.
 */
final class Unions {

    private static final Map<String, Class<?>> EVENTS = Map.ofEntries(
            Map.entry("workflow.started", Events.WorkflowStarted.class),
            Map.entry("workflow.completed", Events.WorkflowCompleted.class),
            Map.entry("message.started", Events.MessageStarted.class),
            Map.entry("message.completed", Events.MessageCompleted.class),
            Map.entry("message.delta", Events.MessageDelta.class),
            Map.entry("node.started", Events.NodeStarted.class),
            Map.entry("node.completed", Events.NodeCompleted.class),
            Map.entry("session.updated", Events.SessionUpdated.class),
            Map.entry("usage", Events.Usage.class),
            Map.entry("ping", Events.Ping.class),
            Map.entry("messages.retracted", Events.MessagesRetracted.class),
            Map.entry("words.waiting", Events.WordsWaiting.class),
            Map.entry("tool.progress", Events.ToolProgress.class));

    private static final Map<String, Class<?>> ENTRIES = Map.ofEntries(
            Map.entry("userMessage", Entries.UserMessage.class),
            Map.entry("agentMessage", Entries.AgentMessage.class),
            Map.entry("toolCall", Entries.ToolCall.class),
            Map.entry("question", Entries.Question.class),
            Map.entry("confirmation", Entries.Confirmation.class),
            Map.entry("task", Entries.Task.class),
            Map.entry("compaction", Entries.Compaction.class),
            Map.entry("dataResponse", Entries.DataResponse.class),
            Map.entry("file", Entries.File.class),
            Map.entry("plan", Entries.Plan.class),
            Map.entry("canvas", Entries.Canvas.class),
            Map.entry("canvasLook", Entries.CanvasLook.class),
            Map.entry("followUps", Entries.FollowUps.class),
            Map.entry("notice", Entries.Notice.class),
            Map.entry("voiceTalk", Entries.VoiceTalk.class));

    private Unions() {
    }

    /** 사건이 싣는 말({@code message}) 또는 Node({@code node}). 둘 다 없으면 빈 노드다. */
    static JsonNode entryOf(JsonNode event) {
        return event.has("message") && event.get("message").isObject() ? event.get("message") : event.path("node");
    }

    static boolean hasEntry(JsonNode event) {
        return !entryOf(event).isMissingNode();
    }

    /** 말·Node 의 {@code phase}(started|completed) 사건인가. */
    static boolean isEntry(JsonNode event, String phase) {
        return hasEntry(event) && event.path("type").asText().endsWith("." + phase);
    }

    static Object readEvent(JsonNode node) throws Exception {
        return read(EVENTS, node);
    }

    static Object readEntry(JsonNode node) throws Exception {
        return read(ENTRIES, node);
    }

    private static Object read(Map<String, Class<?>> kinds, JsonNode node) throws Exception {
        Class<?> kind = kinds.get(node.path("type").asText());
        return kind == null ? node : Contracts.MAPPER.treeToValue(node, kind);
    }
}
