package com.daquv.quviagent.runtime.tool;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;

/**
 * UpdatePlan — 맡은 일의 단계 목록을 통째로 바꿔 쓴다. 목록은 Workflow 마다 하나의 {@code plan} Node 로 같은 id 에 다시 나가고,
 * 세션이 기억해 다음 턴의 프롬프트에 끝나지 않은 계획으로 실린다. 다른 부작용은 없다.
 */
public final class UpdatePlanTool implements ToolHandler {

    public static final String NAME = "UpdatePlan";
    public static final int MAX_TODOS = 20;
    public static final int MAX_CONTENT = 200;
    static final Set<String> STATUSES = Set.of("pending", "in_progress", "completed");

    private static final String HEAD = "This is the work plan made earlier in this conversation. Do not redo finished "
            + "steps; carry on and keep it current with UpdatePlan.\n";

    private static final Map<String, String> MARKS = Map.of("completed", "[done]", "in_progress", "[in progress]",
            "pending", "[pending]");

    private final Consumer<List<Entry.Todo>> keep;

    /** @param keep 받아들인 목록을 세션에 남긴다 — 루프 스레드에서 불린다 */
    public UpdatePlanTool(Consumer<List<Entry.Todo>> keep) {
        this.keep = keep;
    }

    public static ToolDefinition definition() {
        Map<String, Object> todo = new LinkedHashMap<>();
        todo.put("type", "object");
        todo.put("required", List.of("content", "status"));
        todo.put("properties", Map.of(
                "content", Map.of("type", "string", "maxLength", MAX_CONTENT, "description", "One step, in one sentence"),
                "status", Map.of("type", "string", "enum", List.of("pending", "in_progress", "completed"))));
        Map<String, Object> todos = new LinkedHashMap<>();
        todos.put("type", "array");
        todos.put("minItems", 1);
        todos.put("maxItems", MAX_TODOS);
        todos.put("items", todo);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("todos"));
        schema.put("properties", Map.of("todos", todos));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Replaces the step list of the task at hand; nothing else changes. For a task of three or "
                        + "more steps, or one chaining several queries or file operations, call it at the start and "
                        + "again as each step finishes; a question done in one or two calls does not need it. Each "
                        + "call sends the whole list — steps left out are dropped. Only one step may be in_progress; "
                        + "more is refused. The list is kept with this Session and appears in your instructions in "
                        + "later turns. Returns the number of steps by status")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    // 모든 단계를 닫는 호출만이다 — 처음 세우거나 진행 중인 계획과 함께 쓴 글("세 단계로 나눠 보겠습니다")은 일을 하기 전의 말이다.
    @Override
    public boolean leavesNothingToRead(String toolName, Map<String, Object> arguments) {
        if (!canHandle(toolName) || arguments == null) {
            return false;
        }
        try {
            List<Entry.Todo> todos = todosOf(arguments);
            return todos.stream().allMatch(t -> "completed".equals(t.status()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        List<Entry.Todo> todos;
        try {
            todos = todosOf(arguments);
        } catch (IllegalArgumentException e) {
            String code = arguments.get("todos") == null ? ToolResponse.MISSING_ARGUMENT : ToolResponse.INVALID_ARGUMENT;
            return ToolResponse.error(code, e.getMessage());
        }
        keep.accept(todos);
        control.emit(new OrchestratorEvent.EntryCompleted(control.workflowId(),
                new Entry.Plan("plan-" + control.workflowId(), todos)));
        long completed = todos.stream().filter(t -> "completed".equals(t.status())).count();
        long inProgress = todos.stream().filter(t -> "in_progress".equals(t.status())).count();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("steps", todos.size());
        data.put("completed", completed);
        data.put("inProgress", inProgress);
        data.put("pending", todos.size() - completed - inProgress);
        return ToolResponse.success(data);
    }

    /** @throws IllegalArgumentException 모델에게 그대로 줄 거절 사유 */
    static List<Entry.Todo> todosOf(Map<String, Object> arguments) {
        if (!(arguments.get("todos") instanceof List<?> raw) || raw.isEmpty()) {
            throw new IllegalArgumentException("todos is required — the whole list, not only what changed.");
        }
        if (raw.size() > MAX_TODOS) {
            throw new IllegalArgumentException("At most " + MAX_TODOS + " steps — group the small ones.");
        }
        List<Entry.Todo> out = new ArrayList<>();
        int inProgress = 0;
        for (int i = 0; i < raw.size(); i++) {
            Map<?, ?> t = raw.get(i) instanceof Map<?, ?> m ? m : Map.of();
            if (!(t.get("content") instanceof String content) || content.isBlank() || content.length() > MAX_CONTENT) {
                throw new IllegalArgumentException("todos[" + i + "].content must be 1 to " + MAX_CONTENT + " characters.");
            }
            if (!(t.get("status") instanceof String status) || !STATUSES.contains(status)) {
                throw new IllegalArgumentException("todos[" + i + "].status must be one of pending, in_progress, completed.");
            }
            if ("in_progress".equals(status)) {
                inProgress++;
            }
            out.add(new Entry.Todo(content, status));
        }
        if (inProgress > 1) {
            throw new IllegalArgumentException("Only one step can be in_progress at a time.");
        }
        return out;
    }

    /** 다음 턴의 프롬프트에 실을 계획 — 목록이 없으면 null. 다 끝난 목록도 싣는다: 끝난 단계를 다시 하지 않게 하는 것이 그 몫이다. */
    public static String carried(List<Entry.Todo> todos) {
        if (todos == null || todos.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(HEAD);
        for (Entry.Todo t : todos) {
            String mark = MARKS.getOrDefault(t.status(), MARKS.get("pending"));
            // 한 단계가 한 줄이다 — 요약 head 에 적힌 계획을 줄로 되읽는다.
            sb.append("- ").append(mark).append(' ').append(t.content().strip().replaceAll("\\s+", " ")).append('\n');
        }
        return sb.toString();
    }

    /** 요약 head 의 글에서 계획을 뺀 것 — 지금 계획이 다른 자리에 서는 요청에 옛 계획이 함께 서지 않게 한다. */
    public static String withoutCarriedPlan(String headText) {
        String carried = ContextCompactor.carriedOf(headText);
        int at = carried.indexOf(HEAD);
        return at < 0 ? headText : ContextCompactor.withCarried(headText, carried.substring(0, at));
    }

    private static List<Entry.Todo> carriedIn(String headText) {
        String carried = ContextCompactor.carriedOf(headText);
        int at = carried.indexOf(HEAD);
        if (at < 0) {
            return null;
        }
        List<Entry.Todo> out = new ArrayList<>();
        carried.substring(at + HEAD.length()).lines().forEach(line -> MARKS.forEach((status, mark) -> {
            String head = "- " + mark + " ";
            if (line.startsWith(head)) {
                out.add(new Entry.Todo(line.substring(head.length()), status));
            }
        }));
        return out.isEmpty() ? null : out;
    }

    /** 되살린 이력의 마지막 받아들여진 {@code UpdatePlan} 호출의 목록 — 그 호출이 압축에 접혔으면 요약 head 가 적은 것. 없으면 null. */
    public static List<Entry.Todo> lastIn(List<LlmMessage> messages) {
        Set<String> refused = new HashSet<>();
        for (LlmMessage m : messages) {
            if ("tool".equals(m.getRole()) && m.getToolCallId() != null && ToolResponse.isError(m.getContent())) {
                refused.add(m.getToolCallId());
            }
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).getRole())) {
                List<Entry.Todo> carried = carriedIn(messages.get(i).getContent());
                if (carried != null) {
                    return carried;
                }
            }
            List<ToolCall> calls = messages.get(i).getToolCalls();
            if (calls == null) {
                continue;
            }
            for (int j = calls.size() - 1; j >= 0; j--) {
                ToolCall call = calls.get(j);
                if (!NAME.equals(call.getName()) || refused.contains(call.getId()) || call.getArguments() == null) {
                    continue;
                }
                try {
                    return todosOf(call.getArguments());
                } catch (IllegalArgumentException e) {
                    // 거절된 호출의 결과가 이력에 없었다 — 앞 호출을 본다.
                }
            }
        }
        return null;
    }
}
