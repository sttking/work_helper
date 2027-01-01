package com.daquv.quviagent.adapter.nativeloop;

import static com.daquv.quviagent.adapter.nativeloop.ScriptedLlm.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;

/**
 * boundary — 서브에이전트({@code delegate}): 부모 루프가 자식 루프에 일을 넘기고, 같은 MCP 서버·같은 토큰으로 도구를 부르며,
 * 부모는 요약 하나만 받는다. 스크립트된 LLM 스텁과 가짜 MCP 서버(실제 HTTP)로 중지 전파·질문 올림·한도를 잠근다.
 */
class NativeLoopDelegateTest {

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private ScriptedLlm open(ScriptedLlm llm) {
        return open(llm, NativeLoopSettings.DEFAULT, TurnSetup.NONE);
    }

    private ScriptedLlm open(ScriptedLlm llm, NativeLoopSettings settings, TurnSetup setup) {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, settings);
        session = adapter.open(new OpenRequest("conv-1", Optional.empty(), setup, Workspace.none(),
                new McpEntry(mcp.address(), () -> "human-token"), CredentialSource.none(), SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private static boolean isChild(LlmRequest request) {
        return request.getSystemPrompt() != null && request.getSystemPrompt().contains("You are a subagent");
    }

    private static List<LlmRequest> parentRequests(ScriptedLlm llm) {
        return llm.requests.stream().filter(r -> !isChild(r)).toList();
    }

    private static List<LlmRequest> childRequests(ScriptedLlm llm) {
        return llm.requests.stream().filter(NativeLoopDelegateTest::isChild).toList();
    }

    private static List<String> toolNames(LlmRequest request) {
        return request.getTools().stream().map(t -> t.getName()).toList();
    }

    private OrchestratorEvent.WorkflowCompleted completed() throws InterruptedException {
        return (OrchestratorEvent.WorkflowCompleted) log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    private String workflowId() throws InterruptedException {
        return ((OrchestratorEvent.WorkflowStarted) log.await(e -> e instanceof OrchestratorEvent.WorkflowStarted)).workflowId();
    }

    private List<Entry.Task> tasks(boolean completedOnly) {
        List<Entry.Task> out = new java.util.ArrayList<>();
        for (OrchestratorEvent e : log.events) {
            if (e instanceof OrchestratorEvent.EntryStarted s && !completedOnly && s.entry() instanceof Entry.Task t) {
                out.add(t);
            } else if (e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Task t) {
                out.add(t);
            }
        }
        return out;
    }

    /** 상한에 걸려 거절된 delegate 호출이 끝났다는 이벤트가 나올 때까지 기다린다. */
    private void awaitRefusedDelegate() throws InterruptedException {
        log.await(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.ToolCall t
                && t.name().equals("delegate") && t.result() != null && t.result().contains("SUBAGENT_LIMIT"));
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition did not become true in time");
            }
            Thread.sleep(10);
        }
    }

    @Test
    void parentReceivesOnlyTheSummaryAndTheChildsRecordStaysOutOfItsContext() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "find the revenue"))
                .thenText("The subagent found the revenue."));
        llm.when(NativeLoopDelegateTest::isChild)
                .thenTool("c1", "lookup", Map.of("q", "revenue"))
                .thenText("Revenue is 42");

        session.say(new UserInput("what is the revenue?"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        List<LlmRequest> parent = parentRequests(llm);
        assertThat(parent).hasSize(2);
        // 부모가 본 것: 사용자 말, delegate 호출, 결과 하나 — 자식이 부른 lookup 과 그 결과는 없다.
        assertThat(parent.get(1).getMessages()).hasSize(3);
        List<String> results = ScriptedLlm.toolResults(parent.get(1));
        assertThat(results).hasSize(1);
        assertThat(results.get(0)).contains("\"success\":true").contains("Revenue is 42");
        assertThat(parent.get(1).getMessages()).noneMatch(m -> m.getContent() != null
                && m.getContent().contains("result for revenue"));
        // 자식은 새 컨텍스트로 시작한다 — 넘겨 받은 일 하나뿐.
        List<LlmRequest> child = childRequests(llm);
        assertThat(child.get(0).getMessages()).hasSize(1);
        assertThat(child.get(0).getMessages().get(0).getContent()).isEqualTo("find the revenue");

        // 스트림: task entry 이 delegate 호출에 묶이고 자식의 도구 호출이 task 에 묶인다. 자식의 말은 나가지 않는다.
        List<Entry.Task> tasks = tasks(false);
        assertThat(tasks).extracting(Entry.Task::state).containsExactly("run", "run", "ok"); // 가운데는 lastTool 갱신
        assertThat(tasks).allMatch(t -> t.parentId().equals("d1") && t.title().equals("find the revenue"));
        String taskId = tasks.get(0).id();
        List<Entry.ToolCall> childCalls = log.of(OrchestratorEvent.EntryCompleted.class).stream()
                .map(OrchestratorEvent.EntryCompleted::entry).filter(Entry.ToolCall.class::isInstance)
                .map(Entry.ToolCall.class::cast).filter(c -> taskId.equals(c.parentId())).toList();
        assertThat(childCalls).extracting(Entry.ToolCall::name).containsExactly("lookup");
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .filteredOn(Entry.AgentMessage.class::isInstance)
                .extracting(i -> ((Entry.AgentMessage) i).text())
                .containsExactly("The subagent found the revenue.");

        // 같은 사람: 자식의 도구 호출도 같은 서버에 같은 토큰으로 간다.
        assertThat(mcp.calls).hasSize(1);
        assertThat(mcp.authorizations).allMatch("Bearer human-token"::equals);
    }

    @Test
    void childToolsAreASubsetOfTheParentsAndNeverIncludeDelegate() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "look it up", "tools", List.of("lookup")))
                .thenTool("d2", "delegate", Map.of("task", "do everything"))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild).always(req -> LlmResponse.ofText("ok", "raw"));

        session.say(new UserInput("go"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        List<LlmRequest> child = childRequests(llm);
        assertThat(toolNames(child.get(0))).containsExactlyInAnyOrder("lookup", "AskUserQuestion");
        assertThat(toolNames(child.get(1))).containsExactlyInAnyOrder("lookup", "slow", "odd", "AskUserQuestion");
        assertThat(toolNames(parentRequests(llm).get(0))).contains("delegate");
    }

    @Test
    void aChildThatCallsAToolOutsideItsSubsetIsRefusedAndTheServerNeverSeesTheCall() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "look it up", "tools", List.of("lookup")))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild)
                .thenTool("s1", "slow", Map.of())
                .then(req -> LlmResponse.ofText("child saw: " + ScriptedLlm.toolResults(req).get(0), "raw"));

        session.say(new UserInput("go"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(ScriptedLlm.toolResults(childRequests(llm).get(1)).get(0)).contains("TOOL_NOT_AVAILABLE");
        assertThat(mcp.calls).extracting(FakeMcpServer.Call::tool).doesNotContain("slow");
    }

    @Test
    void theTaskNamesTheToolItsChildCalledLastAndEveryChildToolCallPointsAtTheTask() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "look it up"))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild).always(req -> ScriptedLlm.toolResults(req).isEmpty()
                ? LlmResponse.ofToolCalls(List.of(call("l1", "lookup", Map.of())), null, "raw")
                : LlmResponse.ofText("child done", "raw"));

        session.say(new UserInput("go"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        List<Entry.Task> seen = tasks(false);
        String taskId = seen.get(0).id();
        assertThat(seen).extracting(Entry.Task::state).containsExactly("run", "run", "ok");
        assertThat(seen).extracting(Entry.Task::lastTool).containsExactly(null, "lookup", "lookup");
        assertThat(seen).extracting(Entry.Task::id).containsOnly(taskId);
        List<Entry.ToolCall> started = log.of(OrchestratorEvent.EntryStarted.class).stream()
                .map(OrchestratorEvent.EntryStarted::entry).filter(Entry.ToolCall.class::isInstance)
                .map(Entry.ToolCall.class::cast).toList();
        assertThat(started).filteredOn(c -> c.name().equals("lookup")).extracting(Entry.ToolCall::parentId)
                .containsExactly(taskId);
        assertThat(started).filteredOn(c -> c.name().equals("delegate")).extracting(Entry.ToolCall::parentId)
                .containsOnlyNulls();
    }

    @Test
    void aToolOutsideTheParentsListIsRefusedAndNoChildStarts() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "x", "tools", List.of("lookup", "drop_everything")))
                .thenText("could not delegate"));

        session.say(new UserInput("go"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        String result = ScriptedLlm.toolResults(parentRequests(llm).get(1)).get(0);
        assertThat(result).contains("TOOL_NOT_AVAILABLE").contains("drop_everything");
        assertThat(childRequests(llm)).isEmpty();
        assertThat(tasks(false)).isEmpty();
    }

    @Test
    void aChildCannotDelegateFurther() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "go deeper"))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild)
                .thenTool("x1", "delegate", Map.of("task", "deeper still"))
                .then(req -> LlmResponse.ofText("child saw: " + ScriptedLlm.toolResults(req).get(0), "raw"));

        session.say(new UserInput("go"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(ScriptedLlm.toolResults(parentRequests(llm).get(1)).get(0)).contains("TOOL_NOT_AVAILABLE");
        assertThat(tasks(false)).extracting(Entry.Task::id).containsOnly(tasks(false).get(0).id()); // 하나의 task 뿐 — 손자는 없다
    }

    @Test
    void interruptReachesBothRunningChildrenAndTheirTasksEndStopped() throws Exception {
        ScriptedLlm llm = open(llm().thenTools(
                call("d1", "delegate", Map.of("task", "task A")),
                call("d2", "delegate", Map.of("task", "task B"))));
        llm.when(NativeLoopDelegateTest::isChild)
                .always(req -> LlmResponse.ofToolCalls(List.of(call("s1", "slow", Map.of())), null, "raw"));

        session.say(new UserInput("go"));
        waitFor(() -> mcp.slowEntered.get() == 2);
        session.interrupt();

        assertThat(completed().status()).isEqualTo(WorkflowStatus.INTERRUPTED);
        List<Entry.Task> ended = log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.Task.class::isInstance).map(Entry.Task.class::cast).toList();
        assertThat(ended).hasSize(2).extracting(Entry.Task::state).containsOnly("stopped");
        assertThat(ended).extracting(Entry.Task::parentId).containsExactlyInAnyOrder("d1", "d2");
    }

    @Test
    void stoppingTheDelegateCallStopsItsChildAndTheParentGoesOn() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "slow job"))
                .then(req -> LlmResponse.ofText("parent saw: " + ScriptedLlm.toolResults(req).get(0), "raw")));
        llm.when(NativeLoopDelegateTest::isChild).always(req -> ScriptedLlm.toolResults(req).isEmpty()
                ? LlmResponse.ofToolCalls(List.of(call("s1", "slow", Map.of())), null, "raw")
                : LlmResponse.ofText("child went on", "raw"));

        session.say(new UserInput("go"));
        waitFor(() -> mcp.slowEntered.get() == 1);
        assertThat(session.interruptTool("d1")).isTrue();

        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        mcp.slowRelease.countDown();
        Thread.sleep(200);
        // 자식은 끊긴 위임 호출과 함께 섰다 — 풀려난 도구 결과로 다음 LLM 호출을 하지 않는다.
        assertThat(childRequests(llm)).hasSize(1);
        assertThat(tasks(true)).extracting(Entry.Task::state).containsExactly("stopped");
        assertThat(ScriptedLlm.toolResults(parentRequests(llm).get(1)).get(0)).contains("STOPPED_BY_PERSON");
    }

    @Test
    void sayJoinsTheParentOnlyAndTheChildNeverSeesIt() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "slow job"))
                .then(req -> LlmResponse.ofText("parent saw: " + ScriptedLlm.lastUserText(req), "raw")));
        llm.when(NativeLoopDelegateTest::isChild).always(req -> ScriptedLlm.toolResults(req).isEmpty()
                ? LlmResponse.ofToolCalls(List.of(call("s1", "slow", Map.of())), null, "raw")
                : LlmResponse.ofText("child done", "raw"));

        session.say(new UserInput("go"));
        waitFor(() -> mcp.slowEntered.get() == 1);
        assertThat(session.say(new UserInput("more please"))).isEqualTo(SayMode.JOINED);
        mcp.slowRelease.countDown();

        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(childRequests(llm)).allMatch(r -> r.getMessages().stream()
                .noneMatch(m -> "more please".equals(m.getContent())));
        assertThat(ScriptedLlm.lastUserText(parentRequests(llm).get(1))).isEqualTo("more please");
    }

    @Test
    void aChildsQuestionSurfacesAsTheParentSessionsQuestionAndAnswerResolvesIt() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "compare years"))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild)
                .thenTool("ask-1", "AskUserQuestion", Map.of("questions",
                        List.of(Map.of("header", "Year", "question", "Which year?"))))
                .then(req -> LlmResponse.ofText("year " + ScriptedLlm.toolResults(req).get(0), "raw"));

        session.say(new UserInput("go"));
        Entry.Question question = (Entry.Question) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Question)).entry();
        assertThat(question.prompt()).isEqualTo("[Year] Which year?");
        // 자식은 멈춰 있다 — 답이 오기 전에는 다음 호출도 턴 끝도 없다.
        Thread.sleep(200);
        assertThat(childRequests(llm)).hasSize(1);
        assertThat(log.of(OrchestratorEvent.WorkflowCompleted.class)).isEmpty();

        session.answer(question.id(), Answer.ofText("2025"));

        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(ScriptedLlm.toolResults(parentRequests(llm).get(1)).get(0)).contains("year 2025");
        assertThat(log.of(OrchestratorEvent.EntryStarted.class)).extracting(OrchestratorEvent.EntryStarted::entry)
                .filteredOn(Entry.Question.class::isInstance).hasSize(1);
        assertThatThrownBy(() -> session.answer(question.id(), Answer.ofText("again")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void atMostThreeChildrenRunAtOnceAndTheFourthIsRefused() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTools(call("d1", "delegate", Map.of("task", "job 1")),
                        call("d2", "delegate", Map.of("task", "job 2")),
                        call("d3", "delegate", Map.of("task", "job 3")),
                        call("d4", "delegate", Map.of("task", "job 4")))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild).always(req -> ScriptedLlm.toolResults(req).isEmpty()
                ? LlmResponse.ofToolCalls(List.of(call("s1", "slow", Map.of())), null, "raw")
                : LlmResponse.ofText("child done", "raw"));

        session.say(new UserInput("go"));
        waitFor(() -> mcp.slowEntered.get() == 3);
        awaitRefusedDelegate();
        assertThat(mcp.slowEntered.get()).isEqualTo(3);
        mcp.slowRelease.countDown();

        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        List<String> results = ScriptedLlm.toolResults(parentRequests(llm).get(1));
        assertThat(results).hasSize(4);
        assertThat(results).filteredOn(r -> r.contains("SUBAGENT_LIMIT")).hasSize(1);
        assertThat(results).filteredOn(r -> r.contains("\"success\":true")).hasSize(3);
    }

    @Test
    void theDeploymentsLimitReplacesTheAdapterDefault() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTools(call("d1", "delegate", Map.of("task", "job 1")),
                        call("d2", "delegate", Map.of("task", "job 2")))
                .thenText("done"), NativeLoopSettings.DEFAULT.withSubagents(1, 1), TurnSetup.NONE);
        llm.when(NativeLoopDelegateTest::isChild).always(req -> ScriptedLlm.toolResults(req).isEmpty()
                ? LlmResponse.ofToolCalls(List.of(call("s1", "slow", Map.of())), null, "raw")
                : LlmResponse.ofText("child done", "raw"));

        session.say(new UserInput("go"));
        waitFor(() -> mcp.slowEntered.get() == 1);
        awaitRefusedDelegate();
        mcp.slowRelease.countDown();

        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(ScriptedLlm.toolResults(parentRequests(llm).get(1))).filteredOn(r -> r.contains("SUBAGENT_LIMIT"))
                .hasSize(1);
    }

    @Test
    void aChildNeverSpendsMoreToolCallsThanItsBudgetAndStopsWhenItIsUsedUp() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "keep looking", "budget", Map.of("tool_calls", 2)))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild).always(req -> ScriptedLlm.toolResults(req).stream()
                .anyMatch(r -> r.contains("BUDGET_EXHAUSTED"))
                ? LlmResponse.ofText("ran out of budget", "raw")
                // 인자를 매번 바꾼다 — 같은 호출의 되풀이는 한도보다 같은 호출 반복 상한이 먼저 막는다.
                : LlmResponse.ofToolCalls(List.of(call("l" + req.getMessages().size(), "lookup",
                        Map.of("q", "x" + req.getMessages().size()))), null, "raw"));

        session.say(new UserInput("go"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.calls).hasSize(2);
        assertThat(ScriptedLlm.toolResults(parentRequests(llm).get(1)).get(0)).contains("ran out of budget");
    }

    @Test
    void aChildsBudgetComesOutOfTheParentsRemainingNoMatterWhatItAsksFor() throws Exception {
        // 부모 한도 5: delegate 호출 자체가 1 을 쓰므로 자식이 100 을 달라고 해도 4 만 받는다.
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "keep looking", "budget", Map.of("tool_calls", 100)))
                .thenText("done"), new NativeLoopSettings(40, 0.8, 5, 3, 1, 600), TurnSetup.NONE);
        llm.when(NativeLoopDelegateTest::isChild).always(req -> ScriptedLlm.toolResults(req).stream()
                .anyMatch(r -> r.contains("BUDGET_EXHAUSTED"))
                ? LlmResponse.ofText("ran out of budget", "raw")
                // 인자를 매번 바꾼다 — 같은 호출의 되풀이는 한도보다 같은 호출 반복 상한이 먼저 막는다.
                : LlmResponse.ofToolCalls(List.of(call("l" + req.getMessages().size(), "lookup",
                        Map.of("q", "x" + req.getMessages().size()))), null, "raw"));

        session.say(new UserInput("go"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.calls).hasSize(4);
    }

    @Test
    void aChildThatRunsOutOfTimeEndsFailedAndTheParentIsToldWhy() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("d1", "delegate", Map.of("task", "wait forever", "budget", Map.of("seconds", 1)))
                .thenText("done"));
        llm.when(NativeLoopDelegateTest::isChild)
                .always(req -> LlmResponse.ofToolCalls(List.of(call("s1", "slow", Map.of())), null, "raw"));

        session.say(new UserInput("go"));

        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(ScriptedLlm.toolResults(parentRequests(llm).get(1)).get(0))
                .contains("SUBAGENT_FAILED").contains("ran out of time");
        assertThat(tasks(true)).extracting(Entry.Task::state).containsExactly("fail");
    }

    @Test
    void subagentsAreDeclaredAndCanBeSwitchedOffBySettings() throws Exception {
        assertThat(new NativeLoopAdapter(llm(), NativeLoopSettings.DEFAULT).capabilities().subagents()).isTrue();

        ScriptedLlm llm = open(llm().thenText("hi"), new NativeLoopSettings(40, 0.8, 200, 0, 1, 600),
                TurnSetup.NONE);
        session.say(new UserInput("hello"));
        assertThat(completed().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(toolNames(llm.requests.get(0))).doesNotContain("delegate");

        assertThatThrownBy(() -> new NativeLoopSettings(40, 0.8, 200, 3, 2, 600))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
