package com.daquv.quviagent.runtime.subagent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.runtime.loop.LoopBudget;
import com.daquv.quviagent.runtime.loop.RequestXargs;
import com.daquv.quviagent.runtime.loop.SteerMailbox;
import com.daquv.quviagent.runtime.loop.ToolLoop;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.AskUserQuestionTool;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.Toolbox;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;

/**
 * 내장 도구 {@code delegate} — 부모 루프가 일을 넘기면 자식 루프가 새 컨텍스트로 돌고, 부모는 요약 하나만 도구 결과로 받는다.
 *
 * <p>같은 게이트·같은 사람: 자식의 도구 실행기는 부모의 것을 그대로 쓴다(같은 MCP 클라이언트, 같은 토큰). 자식이 보는 도구는
 * 부모 목록의 부분집합이고 {@code delegate} 자신은 빠진다(깊이 1). 한 턴에 하나만 만들어 쓴다 — 동시 자식 수와 부모 한도가
 * 인스턴스에 걸려 있다.
 */
@Slf4j
public final class DelegateTool implements ToolHandler {

    public static final String NAME = "delegate";

    private static final int TITLE_MAX_CHARS = 80;
    // 자식 루프의 LLM 호출 상한 = 도구 호출 몫 + 마지막 답을 쓸 여유.
    private static final int ITERATIONS_BEYOND_TOOL_CALLS = 3;
    private static final ScheduledExecutorService TIMER = timer();

    private final Config config;
    private final AtomicInteger active = new AtomicInteger();

    /**
     * @param inheritedTools    자식이 물려받을 수 있는 도구 정의 — 부모의 도구에서 {@code delegate} 를 뺀 것
     * @param inheritedHandlers 그 도구들의 실행기. 부모와 같은 인스턴스를 쓴다
     * @param gate              부모의 턴이 지나는 문 — Group 이 먼저 묻게 한 도구는 자식이 불러도 여기서 묻는다
     * @param childSystemPrompt 자식의 system prompt (부모의 것에 서브에이전트 지침을 얹은 것)
     * @param parentBudget      부모의 남은 한도 — 자식의 몫을 여기서 뗀다
     * @param parentSink        부모 대화의 이벤트 출구
     * @param toolLimits        자식의 도구 호출 하나의 제한 — 물려받은 도구가 부모의 제한으로 지어졌으므로 부모와 같아야 한다
     * @param cacheKey          부모 대화의 cache 라우팅 키 — 자식도 같은 대화의 요청이다. null 이면 싣지 않는다
     * @param xargs             자식의 호출마다 싣는 {@code vllm_xargs}(Decoding Rule) — 맡길 때마다 하나를 받는다. null 이면 싣지 않는다
     */
    public record Config(Supplier<LlmClient> llm, ContextCompactor compactor, int compactBudgetTokens,
                         List<ToolDefinition> inheritedTools, List<ToolHandler> inheritedHandlers,
                         ToolGate gate, String childSystemPrompt, LoopBudget parentBudget, EventSink parentSink,
                         int maxSubagents, int defaultSeconds, ToolSupervisor.Limits toolLimits, String cacheKey,
                         Supplier<RequestXargs> xargs) {
    }

    public DelegateTool(Config config) {
        this.config = config;
    }

    public static ToolDefinition definition() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("task", Map.of("type", "string", "description",
                "What the subagent must do, with everything it needs to know — it starts with an empty context and "
                        + "does not see this conversation."));
        props.put("skill", Map.of("type", "string", "description",
                "Optional name of the working style or skill the subagent should follow."));
        props.put("tools", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "Optional names of the tools the subagent may use. Must be a subset of your own tools; omit to give it "
                        + "all of them (except delegate). AskUserQuestion is always available."));
        props.put("budget", Map.of("type", "object", "description",
                "Optional limits, taken from your own remaining budget.",
                "properties", Map.of(
                        "tool_calls", Map.of("type", "integer", "description", "Most tool calls the subagent may make."),
                        "seconds", Map.of("type", "integer", "description", "Most seconds the subagent may run."))));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("task"));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Hand a self-contained piece of work to a subagent that runs in its own fresh context "
                        + "with the same access as you, and get back only its summary. Use it to keep long tool "
                        + "output out of your own context or to run independent pieces in parallel (several delegate "
                        + "calls in one response run at the same time). A subagent cannot delegate further.")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public boolean parallel() {
        return true;
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Object t = arguments.get("task");
        if (!(t instanceof String task) || task.isBlank()) {
            return ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR, "'task' is required.");
        }
        List<String> requestedTools;
        try {
            requestedTools = toolNames(arguments.get("tools"));
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR, e.getMessage());
        }
        Integer toolCalls;
        Integer seconds;
        try {
            Map<?, ?> budget = arguments.get("budget") instanceof Map<?, ?> m ? m : Map.of();
            toolCalls = positive(budget.get("tool_calls"), "budget.tool_calls");
            seconds = positive(budget.get("seconds"), "budget.seconds");
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR, e.getMessage());
        }

        List<ToolDefinition> childTools = new ArrayList<>();
        if (requestedTools == null) {
            childTools.addAll(config.inheritedTools());
        } else {
            Set<String> own = new HashSet<>();
            config.inheritedTools().forEach(d -> own.add(d.getName()));
            // 부모 목록 밖의 도구는 이름을 하나라도 넓히면 통째로 거절한다 — 조용히 걸러 내면 부모가 잘못 알고 일을 맡긴다.
            List<String> outside = requestedTools.stream().filter(n -> !own.contains(n)).toList();
            if (!outside.isEmpty()) {
                return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE,
                        "The subagent can only use a subset of your own tools; not available to you: " + outside);
            }
            config.inheritedTools().stream().filter(d -> requestedTools.contains(d.getName()))
                    .forEach(childTools::add);
        }
        // 질문 길은 항상 열어 둔다 — 자식의 질문은 부모 대화의 질문으로 올라간다.
        if (childTools.stream().noneMatch(d -> AskUserQuestionTool.NAME.equals(d.getName()))) {
            config.inheritedTools().stream().filter(d -> AskUserQuestionTool.NAME.equals(d.getName())).findFirst()
                    .ifPresent(childTools::add);
        }

        if (active.incrementAndGet() > config.maxSubagents()) {
            active.decrementAndGet();
            return ToolResponse.error(ToolResponse.SUBAGENT_LIMIT, "At most " + config.maxSubagents()
                    + " subagents may run at the same time. Wait for one to finish, then delegate again.");
        }
        LoopBudget budget = null;
        try {
            // 기본 몫은 부모 남은 한도를 (동시 자식 수 + 부모 자신)으로 나눈 한 칸 — 자식들이 부모의 도구 호출까지 먹지 않는다.
            int defaultCalls = Math.max(1, config.parentBudget().remainingToolCalls() / (config.maxSubagents() + 1));
            Duration limit = Duration.ofSeconds(seconds != null ? seconds : config.defaultSeconds());
            budget = config.parentBudget().lend(toolCalls != null ? toolCalls : defaultCalls, Instant.now().plus(limit));
            if (budget == null) {
                return ToolResponse.error(ToolResponse.BUDGET_EXHAUSTED,
                        "Not enough of your own tool-call budget or time is left to start a subagent.");
            }
            return runChild(control, toolCallId, task, (String) arguments.get("skill"), childTools, requestedTools,
                    budget);
        } finally {
            if (budget != null) {
                budget.giveBack();
            }
            active.decrementAndGet();
        }
    }

    private String runChild(WorkflowControl parent, String toolCallId, String task, String skill,
                            List<ToolDefinition> childTools, List<String> requestedTools, LoopBudget budget) {
        String taskId = "task-" + UUID.randomUUID().toString().substring(0, 8);
        String workflowId = parent.workflowId();
        String title = titleOf(task);
        AtomicReference<String> lastTool = new AtomicReference<>();
        EventSink childSink = childSink(taskId, title, toolCallId, lastTool);
        WorkflowControl child = parent.forChild(taskId, childSink);
        AtomicBoolean timedOut = new AtomicBoolean();
        AtomicReference<ScheduledFuture<?>> timeout = new AtomicReference<>();
        cancelAt(budget, child, timedOut, timeout);
        // 이 위임 호출만 끊기거나(사람·제한 시간) 부모 루프가 호출을 놓으면 자식도 선다 — 턴 취소는 이미 forChild 가 전한다.
        parent.onToolAbandoned(toolCallId, child::cancel);
        config.parentSink().emit(new OrchestratorEvent.EntryStarted(workflowId, new Entry.Task(taskId, title, "run", toolCallId)));

        List<LlmMessage> conversation = new ArrayList<>();
        conversation.add(LlmMessage.user(task));
        String base = skill == null || skill.isBlank() ? config.childSystemPrompt()
                : config.childSystemPrompt() + "\n\nWork in this style: " + skill.strip();
        // 자식의 답은 사람에게 가지 않고 부모가 읽는다 — 카드는 부모의 답에 선다. 부모가 이름으로 고른 도구는 자식이 곧 쓸 도구라
        // 정의째 싣는다 — 이름만 싣고 펼치게 하면 고른 도구마다 한 번을 치른다. 고르지 않았으면 부모와 같은 기본값이다.
        Toolbox toolbox = new Toolbox(childTools, config.inheritedHandlers()).withoutAnswerShaping()
                .asking(config.gate())
                .deferring(conversation, requestedTools == null ? List.of() : requestedTools);
        String system = toolbox.withCatalog(base);
        int iterations = budget.remainingToolCalls() + ITERATIONS_BEYOND_TOOL_CALLS;
        int granted = budget.remainingToolCalls();
        ToolLoop.Result result;
        child.attach();
        try {
            result = new ToolLoop(config.llm(), config.compactor(), config.compactBudgetTokens(), iterations, null,
                    config.toolLimits(), config.cacheKey())
                    .run(new ToolLoop.Run(system, conversation, toolbox, new SteerMailbox(), child, childSink, budget,
                            null, null, null, null, config.xargs() == null ? null : config.xargs().get()));
        } catch (RuntimeException e) {
            log.warn("subagent {} crashed", taskId, e);
            result = new ToolLoop.Result(WorkflowStatus.FAILED, e.getMessage());
        } finally {
            child.detach();
            timeout.get().cancel(false);
            parent.clearAbandonHook(toolCallId);
            child.leaveParent();
        }

        String summary = lastAssistantText(conversation);
        String state;
        String response;
        if (timedOut.get()) {
            state = "fail";
            response = ToolResponse.error(ToolResponse.SUBAGENT_FAILED,
                    "The subagent ran out of time before it finished." + partial(summary));
        } else if (result.status() == WorkflowStatus.INTERRUPTED) {
            state = "stopped";
            response = ToolResponse.error(ToolResponse.INTERRUPTED, "The subagent was interrupted.");
        } else if (result.status() == WorkflowStatus.FAILED) {
            state = "fail";
            response = ToolResponse.error(ToolResponse.SUBAGENT_FAILED,
                    "The subagent failed: " + result.error() + partial(summary));
        } else if (summary.isBlank()) {
            state = "fail";
            response = ToolResponse.error(ToolResponse.SUBAGENT_FAILED, "The subagent finished without a summary.");
        } else {
            state = "ok";
            response = success(taskId, summary, granted - budget.remainingToolCalls());
        }
        config.parentSink().emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.Task(taskId, title, state, toolCallId, lastTool.get())));
        return response;
    }

    // 시한은 자식이 사람의 답을 기다린 만큼 미뤄진다 — 때가 되면 다시 재어 본다.
    private static void cancelAt(LoopBudget budget, WorkflowControl child, AtomicBoolean timedOut,
                                 AtomicReference<ScheduledFuture<?>> timer) {
        long millis = Math.max(1, Duration.between(Instant.now(), budget.deadline()).toMillis());
        timer.set(TIMER.schedule(() -> {
            if (!budget.timedOut()) {
                cancelAt(budget, child, timedOut, timer);
                return;
            }
            timedOut.set(true);
            child.cancel();
        }, millis, TimeUnit.MILLISECONDS));
    }

    /** 자식의 이벤트 중 부모 스트림에 나가는 것 — 도구 호출(task 에 묶어)·쓰기 확인·사용량·한도·알림. 자식의 말과 기록은 나가지 않는다. */
    private EventSink childSink(String taskId, String title, String delegateCallId, AtomicReference<String> lastTool) {
        EventSink out = config.parentSink();
        return event -> {
            if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.ToolCall tc) {
                out.emit(new OrchestratorEvent.EntryStarted(s.workflowId(), tc.withParent(taskId)));
                // 접힌 task 가 안을 열지 않고도 지금 무엇을 하는지 보이게 같은 id 로 다시 낸다.
                lastTool.set(tc.name());
                out.emit(new OrchestratorEvent.EntryStarted(s.workflowId(),
                        new Entry.Task(taskId, title, "run", delegateCallId, tc.name())));
            } else if (event instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.ToolCall tc) {
                out.emit(new OrchestratorEvent.EntryCompleted(c.workflowId(), tc.withParent(taskId)));
            } else if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation) {
                out.emit(event);
            } else if (event instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Confirmation) {
                out.emit(event);
            } else if (event instanceof OrchestratorEvent.Usage || event instanceof OrchestratorEvent.Limit
                    || event instanceof OrchestratorEvent.Notice) {
                out.emit(event);
            }
        };
    }

    private static String success(String taskId, String summary, int toolCallsUsed) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        body.put("task", taskId);
        body.put("summary", summary);
        // 산출물 참조 자리 — 자체 루프에 작업 공간이 붙으면 여기에 파일 참조가 실린다.
        body.put("artifacts", List.of());
        body.put("toolCalls", toolCallsUsed);
        try {
            return JsonMappers.DEFAULT.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR, "The subagent's summary could not be encoded.");
        }
    }

    private static String partial(String summary) {
        return summary.isBlank() ? "" : " What it had so far: " + summary;
    }

    private static String lastAssistantText(List<LlmMessage> conversation) {
        for (int i = conversation.size() - 1; i >= 0; i--) {
            LlmMessage m = conversation.get(i);
            if ("assistant".equals(m.getRole()) && m.getContent() != null && !m.getContent().isBlank()) {
                return m.getContent().strip();
            }
        }
        return "";
    }

    private static String titleOf(String task) {
        String line = task.strip().lines().findFirst().orElse("").strip();
        return line.length() <= TITLE_MAX_CHARS ? line : line.substring(0, TITLE_MAX_CHARS - 1) + "…";
    }

    private static List<String> toolNames(Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("'tools' must be a list of tool names.");
        }
        List<String> names = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof String s) || s.isBlank()) {
                throw new IllegalArgumentException("'tools' must be a list of tool names.");
            }
            names.add(s);
        }
        return names;
    }

    private static Integer positive(Object raw, String name) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Number n) || n.intValue() <= 0 || n.doubleValue() != n.intValue()) {
            throw new IllegalArgumentException("'" + name + "' must be a positive integer.");
        }
        return n.intValue();
    }

    private static ScheduledExecutorService timer() {
        ScheduledThreadPoolExecutor t = new ScheduledThreadPoolExecutor(1, r -> {
            Thread th = new Thread(r, "nativeloop-subagent-timer");
            th.setDaemon(true);
            return th;
        });
        t.setRemoveOnCancelPolicy(true);
        return t;
    }
}
