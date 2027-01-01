package com.daquv.quviagent.adapter.claude;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.StreamSupport;

import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * orchestrator-wire v1 의 항목을 어댑터의 {@link Entry} 으로 읽는다. 읽는 쪽은 모르는 필드를 무시하고 모르는 종류는 버리지 않고
 * 비어 있는 값으로 돌려준다(호출한 쪽이 debug notice 로 올린다).
 */
final class ClaudeWire {

    /** 요청에 대한 답의 {@code type}. 이 밖의 줄은 턴 안의 사건이다. */
    static final Set<String> REPLIES = Set.of("opened", "said", "answered", "interrupted", "refreshed", "withdrawn", "yielded", "tasks",
            "taskStopped", "closed", "status", "acked", "error");

    private ClaudeWire() {
    }

    static boolean isReply(JsonNode line) {
        return line.hasNonNull("id") && REPLIES.contains(line.path("type").asText(""));
    }

    /** @param workflow 항목이 선 턴 — 사이드카가 스스로 센 번호(사람의 말 u1, 압축 c1)는 이 턴 안에서만 하나라 턴의 id 를 앞에 붙인다 */
    static Optional<Entry> entry(String workflow, JsonNode n) {
        String id = n.path("id").asText("");
        return switch (n.path("type").asText("")) {
            case "agentMessage" -> Optional.of(new Entry.AgentMessage(id, n.path("text").asText("")));
            case "toolCall" -> Optional.of(toolCall(id, n));
            case "question" -> Optional.of(new Entry.Question(id, n.path("prompt").asText(""), strings(n.path("options")),
                    n.path("allowFreeText").asBoolean(true), questions(n.path("questions")), text(n, "answer"),
                    n.path("async").asBoolean(false)));
            case "userMessage" -> Optional.of(new Entry.UserMessage(workflow + "." + id, n.path("text").asText(""),
                    n.path("joined").asBoolean(false)));
            case "compaction" -> Optional.of(new Entry.Compaction(workflow + "." + id, 0, 0, compactionSummary(n)));
            case "task" -> Optional.of(new Entry.Task(id, n.path("title").asText(""), n.path("state").asText("run"),
                    text(n, "parentId"), null, text(n, "kind")));
            case "plan" -> Optional.of(new Entry.Plan("plan-" + workflow, StreamSupport.stream(
                    n.path("todos").spliterator(), false).map(t -> new Entry.Todo(t.path("content").asText(""),
                    t.path("status").asText("pending"))).toList()));
            default -> Optional.empty();
        };
    }

    static BackgroundTask backgroundTask(JsonNode n) {
        return new BackgroundTask(n.path("id").asText(""), n.path("kind").asText(""), text(n, "title"), text(n, "agent"),
                text(n, "workflow"), n.hasNonNull("startedAt") ? n.get("startedAt").asLong() : null,
                n.hasNonNull("tokens") ? n.get("tokens").asLong() : null,
                n.hasNonNull("toolCalls") ? n.get("toolCalls").asInt() : null, text(n, "lastTool"), text(n, "summary"),
                text(n, "prompt"));
    }

    @SuppressWarnings("unchecked")
    private static Entry toolCall(String id, JsonNode n) {
        Map<String, Object> args = n.path("arguments").isObject()
                ? JsonMappers.DEFAULT.convertValue(n.get("arguments"), Map.class) : Map.of();
        return new Entry.ToolCall(id, n.path("name").asText(""), args, n.path("state").asText("running"), text(n, "result"),
                instant(n, "startedAt"), instant(n, "endedAt"), text(n, "errorCode"), text(n, "stopReason"),
                text(n, "parentId"));
    }

    // Claude 는 메시지 수가 아니라 토큰 수로 압축을 말한다.
    private static String compactionSummary(JsonNode n) {
        if (n.hasNonNull("summary")) {
            return n.get("summary").asText();
        }
        if (n.has("beforeTokens") && n.has("afterTokens")) {
            return n.get("beforeTokens").asLong() + " → " + n.get("afterTokens").asLong() + " tokens";
        }
        return null;
    }

    // 질문의 구조는 사이드카가 Claude 의 AskUserQuestion 인자에서 옮긴 그대로다 — 읽지 못하면 글(prompt)만으로 묻는다.
    private static List<UserQuestion> questions(JsonNode array) {
        if (!array.isArray()) {
            return List.of();
        }
        try {
            return List.of(JsonMappers.DEFAULT.treeToValue(array, UserQuestion[].class));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return List.of();
        }
    }

    private static List<String> strings(JsonNode array) {
        if (!array.isArray()) {
            return List.of();
        }
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asText).toList();
    }

    static String text(JsonNode n, String field) {
        return n.hasNonNull(field) ? n.get(field).asText() : null;
    }

    private static Instant instant(JsonNode n, String field) {
        return n.hasNonNull(field) && n.get(field).canConvertToLong() ? Instant.ofEpochMilli(n.get(field).asLong()) : null;
    }

    /** {@code usage} 의 모델별 합계. 싣지 않는 사이드카이면 null. */
    static OrchestratorEvent.ModelTokens models(JsonNode usage) {
        List<OrchestratorEvent.ModelTokens.Model> models = new ArrayList<>();
        for (JsonNode m : usage.path("models")) {
            models.add(new OrchestratorEvent.ModelTokens.Model(m.path("model").asText(null), m.path("inputTokens").asLong(),
                    m.path("cachedInputTokens").asLong(), m.path("outputTokens").asLong()));
        }
        return models.isEmpty() ? null : new OrchestratorEvent.ModelTokens("claude", usage.path("fromZero").asBoolean(false)
                ? OrchestratorEvent.ModelTokens.Count.RUNNING_FROM_ZERO : OrchestratorEvent.ModelTokens.Count.RUNNING, models);
    }
}
