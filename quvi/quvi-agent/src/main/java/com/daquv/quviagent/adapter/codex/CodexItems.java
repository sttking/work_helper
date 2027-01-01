package com.daquv.quviagent.adapter.codex;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.mcp.McpResultText;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * app-server 의 thread entry 을 어댑터의 {@link Entry} 으로 읽는다. 읽는 쪽은 모르는 필드를 무시하고, 모르는 종류는 버리지 않고 비어
 * 있는 값으로 돌려준다(호출한 쪽이 debug notice 로 올린다).
 */
final class CodexItems {

    /** 릴레이 서버의 이름 — 이 서버의 도구는 이름 앞에 서버를 붙이지 않는다. */
    static final String RELAY = "relay";

    /** 항목에 싣는 도구 결과의 글자 상한 — Claude Code 사이드카의 {@code RESULT_MAX_CHARS} 와 같은 값이다. */
    static final int RESULT_MAX_CHARS = 100_000;

    private CodexItems() {
    }

    /**
     * 사람에게 보이지 않는 종류 — 모델의 속말·계획과, 이 어댑터가 쓰지 않거나 끈 기능(검토 모드·클라이언트 도구·이미지 만들기)이라 항목으로 올리지
     * 않는다. 버리는 종류는 여기 이름으로 적는다 — 적지 않은 종류는 모르는 것으로 알려진다.
     */
    static boolean isInternal(String type) {
        return switch (type) {
            case "reasoning", "plan", "hookPrompt", "functionCallOutput", "sleep", "enteredReviewMode",
                    "exitedReviewMode", "dynamicToolCall", "imageGeneration" -> true;
            default -> false;
        };
    }

    /**
     * {@code subAgentActivity} 는 여기서 읽지 않는다 — 소식 여럿이 서브에이전트 하나의 한 줄이라 세션이 묶는다({@link #taskState}).
     *
     * @param ended 끝났다는 알림으로 온 것 — 자기 상태를 싣지 않는 종류(웹 검색·이미지 보기)의 상태가 된다
     */
    static Optional<Entry> entry(JsonNode n, boolean joined, boolean ended) {
        String id = n.path("id").asText("");
        return switch (n.path("type").asText("")) {
            case "agentMessage" -> Optional.of(asksLater(n) ? question(id, n)
                    : new Entry.AgentMessage(id, n.path("text").asText("")));
            case "userMessage" -> Optional.of(new Entry.UserMessage(id, userText(n.path("content")), joined));
            case "mcpToolCall" -> Optional.of(mcpToolCall(id, n));
            case "commandExecution" -> Optional.of(commandExecution(id, n));
            case "fileChange" -> Optional.of(fileChange(id, n));
            case "webSearch" -> Optional.of(toolCall(id, "webSearch", webSearchArguments(n), ended ? "completed" : "running", null, n,
                    null));
            case "imageView" -> Optional.of(toolCall(id, "imageView", Map.of("name", fileName(n.path("path").asText(""))),
                    ended ? "completed" : "running", null, n, null));
            // 기다림은 서브에이전트가 아니라 부모가 부른 도구다.
            case "collabAgentToolCall" -> Optional.of("wait".equals(n.path("tool").asText(""))
                    ? toolCall(id, "wait", Map.of(), state(n.path("status").asText("")), null, n, null)
                    : new Entry.Task(id, collabTitle(n), collabState(n.path("status").asText("")), null));
            case "contextCompaction" -> Optional.of(new Entry.Compaction(id, 0, 0, null));
            default -> Optional.empty();
        };
    }

    // 답을 기다리지 않고 묻는 도구(request_user_input_async)는 질문을 선택지까지 글로 푼 에이전트의 말로 온다.
    private static boolean asksLater(JsonNode n) {
        return "async".equals(n.path("delivery").asText()) && !n.path("questions").isEmpty();
    }

    private static Entry question(String id, JsonNode n) {
        List<UserQuestion> asked = new ArrayList<>();
        for (JsonNode q : n.path("questions")) {
            List<UserQuestion.Option> options = new ArrayList<>();
            q.path("options").forEach(o -> options.add(new UserQuestion.Option(o.asText(""), null)));
            asked.add(new UserQuestion("", q.path("title").asText(""), options, false));
        }
        List<String> options = asked.size() == 1
                ? asked.get(0).options().stream().map(UserQuestion.Option::label).toList() : List.of();
        return new Entry.Question(id, n.path("text").asText(""), options, true, List.copyOf(asked), null, true);
    }

    /** 계획은 부를 때마다 목록 전체로 온다 — 자체 루프의 {@code UpdatePlan} 과 같이 턴에 하나이고 같은 id 로 바꿔 끼운다. */
    static Optional<Entry> plan(String workflowId, JsonNode steps) {
        List<Entry.Todo> todos = new ArrayList<>();
        for (JsonNode s : steps) {
            String status = s.path("status").asText("");
            todos.add(new Entry.Todo(s.path("step").asText(""), "inProgress".equals(status) ? "in_progress" : status));
        }
        return todos.isEmpty() ? Optional.empty() : Optional.of(new Entry.Plan("plan-" + workflowId, todos));
    }

    /** 서브에이전트 소식의 {@code kind} → {@link Entry.Task} 의 상태. 항목의 시작·끝은 소식이 전해졌다는 뜻일 뿐이라 보지 않는다. */
    static String taskState(String kind) {
        return switch (kind) {
            case "completed" -> "ok";
            case "interrupted" -> "stopped";
            default -> "run";
        };
    }

    /** {@code /root/t1} → {@code t1}. */
    static String taskTitle(String agentPath) {
        return fileName(agentPath);
    }

    private static String fileName(String path) {
        return path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
    }

    // 검색이면 검색어, 페이지를 열었거나 그 안에서 찾았으면 주소. 시작 때는 아직 비어 있을 수 있다.
    private static Map<String, Object> webSearchArguments(JsonNode n) {
        JsonNode action = n.path("action");
        Map<String, Object> args = new LinkedHashMap<>();
        putText(args, "url", action.path("url"));
        if (!args.isEmpty()) {
            putText(args, "pattern", action.path("pattern"));
            return args;
        }
        if (action.path("queries").size() > 1) {
            List<String> queries = new ArrayList<>();
            action.get("queries").forEach(q -> queries.add(q.asText("")));
            args.put("queries", queries);
            return args;
        }
        putText(args, "query", n.path("query"));
        if (args.isEmpty()) {
            putText(args, "query", action.path("query"));
        }
        return args;
    }

    private static void putText(Map<String, Object> args, String name, JsonNode value) {
        if (value.isTextual() && !value.asText().isBlank()) {
            args.put(name, value.asText());
        }
    }

    static String userText(JsonNode content) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : content) {
            if ("text".equals(part.path("type").asText()) && part.hasNonNull("text")) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(part.get("text").asText());
            }
        }
        return sb.toString();
    }

    private static Entry mcpToolCall(String id, JsonNode n) {
        String server = n.path("server").asText("");
        String tool = n.path("tool").asText("");
        String name = RELAY.equals(server) || server.isEmpty() ? tool : server + "__" + tool;
        String status = n.path("status").asText("");
        String result = null;
        String errorCode = null;
        if (n.hasNonNull("error")) {
            result = n.path("error").path("message").asText(null);
            errorCode = "mcp_error";
        } else if (n.hasNonNull("result")) {
            result = Objects.requireNonNullElse(McpResultText.of(n.get("result")), "");
        }
        // 릴레이는 스스로 잘라 뺀 글자 수를 끝에 적는다 — 또 자르면 그 알림이 지워지고 뺀 수가 틀린다.
        if (!RELAY.equals(server)) {
            result = capped(result);
        }
        return toolCall(id, name, arguments(n.get("arguments")), state(status), result, n, errorCode);
    }

    private static String capped(String result) {
        if (result == null || result.length() <= RESULT_MAX_CHARS) {
            return result;
        }
        // 서로게이트 쌍의 가운데를 자르면 저장할 수 없는 글자가 남는다.
        int kept = Character.isHighSurrogate(result.charAt(RESULT_MAX_CHARS - 1)) ? RESULT_MAX_CHARS - 1 : RESULT_MAX_CHARS;
        return result.substring(0, kept) + "\n... [" + (result.length() - kept) + " chars omitted]";
    }

    private static Entry commandExecution(String id, JsonNode n) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("command", n.path("command").asText(""));
        if (n.hasNonNull("cwd")) {
            args.put("cwd", n.get("cwd").asText());
        }
        String status = n.path("status").asText("");
        String result = n.hasNonNull("aggregatedOutput") ? capped(n.get("aggregatedOutput").asText()) : null;
        String code = "declined".equals(status) ? "declined"
                : n.hasNonNull("exitCode") && n.get("exitCode").asInt() != 0 ? "exit_" + n.get("exitCode").asInt() : null;
        return toolCall(id, "commandExecution", args, state(status), result, n, code);
    }

    private static Entry fileChange(String id, JsonNode n) {
        List<String> paths = new ArrayList<>();
        for (JsonNode c : n.path("changes")) {
            paths.add(c.path("path").asText(""));
        }
        String status = n.path("status").asText("");
        return toolCall(id, "fileChange", Map.of("paths", paths), state(status), null, n,
                "declined".equals(status) ? "declined" : null);
    }

    private static Entry toolCall(String id, String name, Map<String, Object> args, String state, String result, JsonNode n,
                                  String errorCode) {
        Instant started = instant(n, "startedAtMs");
        Instant ended = "running".equals(state) ? null : instant(n, "completedAtMs");
        return new Entry.ToolCall(id, name, args, state, "running".equals(state) ? null : result, started, ended,
                "running".equals(state) ? null : errorCode, null);
    }

    /** {@code inProgress | completed | failed | declined} → 항목의 {@code running | completed | failed}. */
    private static String state(String status) {
        return switch (status) {
            case "completed" -> "completed";
            case "failed", "declined" -> "failed";
            default -> "running";
        };
    }

    private static String collabState(String status) {
        return switch (status) {
            case "completed" -> "ok";
            case "failed" -> "fail";
            case "interrupted" -> "stopped";
            default -> "run";
        };
    }

    private static String collabTitle(JsonNode n) {
        String prompt = n.path("prompt").asText("");
        String tool = n.path("tool").asText("");
        return prompt.isBlank() ? tool : tool + ": " + prompt;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> arguments(JsonNode args) {
        return args != null && args.isObject() ? JsonMappers.DEFAULT.convertValue(args, Map.class) : Map.of();
    }

    private static Instant instant(JsonNode n, String field) {
        return n.hasNonNull(field) && n.get(field).canConvertToLong() ? Instant.ofEpochMilli(n.get(field).asLong()) : null;
    }
}
