package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.UserQuestion;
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
import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.llm.common.LlmCancelledException;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;

/**
 * boundary — 자체 루프 어댑터가 한 사람의 질문을 끝까지 돌리는 길. 스크립트된 LLM 스텁과 가짜 MCP 서버(실제 HTTP)로
 * 합류·질문 대기·중지와 모르는 입력의 처리를 잠근다.
 */
class NativeLoopAdapterTest {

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
        return open(llm, NativeLoopSettings.DEFAULT);
    }

    private ScriptedLlm open(ScriptedLlm llm, NativeLoopSettings settings) {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, settings);
        session = adapter.open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                new McpEntry(mcp.address(), () -> "human-token"), CredentialSource.none(), SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private OrchestratorEvent workflowCompleted(String workflowId) throws InterruptedException {
        return log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && c.workflowId().equals(workflowId));
    }

    private static Entry failureOf(EventLog log) {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.Failure.class::isInstance).findFirst().orElseThrow();
    }

    private String onlyWorkflowId() throws InterruptedException {
        return ((OrchestratorEvent.WorkflowStarted) log.await(e -> e instanceof OrchestratorEvent.WorkflowStarted)).workflowId();
    }

    @Test
    void questionToolCallAndAnswerComeOutAsNormalizedEvents() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("lookup")
                .thenTool("call-1", "lookup", Map.of("q", "revenue"))
                .then(req -> LlmResponse.ofText("Revenue is 42. " + ScriptedLlm.toolResults(req).get(1), "raw")));

        assertThat(session.say(new UserInput("what is the revenue?"))).isEqualTo(SayMode.STARTED);
        String workflow = onlyWorkflowId();
        workflowCompleted(workflow);

        List<OrchestratorEvent> events = log.events;
        assertThat(events.get(0)).isEqualTo(new OrchestratorEvent.WorkflowStarted(workflow));
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(e -> e.entry())
                .anyMatch(i -> i instanceof Entry.UserMessage u && u.text().equals("what is the revenue?") && !u.joined());
        Entry.ToolCall started = log.of(OrchestratorEvent.EntryStarted.class).stream().map(OrchestratorEvent.EntryStarted::entry)
                .filter(Entry.ToolCall.class::isInstance).map(Entry.ToolCall.class::cast)
                .filter(c -> !"LoadTools".equals(c.name())).findFirst().orElseThrow();
        assertThat(started.name()).isEqualTo("lookup");
        assertThat(started.state()).isEqualTo("running");
        Entry.ToolCall done = log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.ToolCall.class::isInstance).map(Entry.ToolCall.class::cast)
                .filter(c -> !"LoadTools".equals(c.name())).findFirst().orElseThrow();
        assertThat(done.state()).isEqualTo("completed");
        assertThat(done.result()).isEqualTo("result for revenue");
        // 진행 기록은 호출 시점에 서고 끝에서 닫힌다 — 시작 이벤트는 시작 시각만, 끝 이벤트는 같은 시작 시각과 끝 시각을 싣는다.
        assertThat(started.startedAt()).isNotNull();
        assertThat(started.endedAt()).isNull();
        assertThat(done.startedAt()).isEqualTo(started.startedAt());
        assertThat(done.endedAt()).isAfterOrEqualTo(done.startedAt());
        assertThat(done.errorCode()).isNull();
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .anyMatch(i -> i instanceof Entry.AgentMessage m && m.text().contains("Revenue is 42"));
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow);
        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);

        // 도구는 런타임에 발견한 목록이다 — 서버의 도구는 모두 이름만 서고(LoadTools 로 펼친다) 내장 도구(AskUserQuestion·delegate)가
        // 정의째 더해진다(작업 공간이 없어 제품 skill 이 하나도 서지 않으니 Skill 도 없다).
        assertThat(llm.requests.get(0).getTools()).extracting(t -> t.getName())
                .containsExactlyInAnyOrder("AskUserQuestion", "LoadTools", "delegate");
        assertThat(ScriptedLlm.linkedTools(llm.requests.get(0))).contains("lookup", "slow", "odd");
        // 신원은 토큰이 싣고 도구 인자에는 싣지 않는다.
        assertThat(mcp.calls).hasSize(1);
        assertThat(mcp.calls.get(0).arguments()).isEqualTo(Map.of("q", "revenue"));
        assertThat(mcp.authorizations).allMatch("Bearer human-token"::equals);
    }

    @Test
    void sayDuringAWorkflowJoinsAtTheNextToolBoundaryAndShapesTheSameWorkflowsAnswer() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("slow")
                .thenTool("call-1", "slow", Map.of())
                .then(req -> LlmResponse.ofText("answering: " + ScriptedLlm.lastUserText(req), "raw")));

        assertThat(session.say(new UserInput("first question"))).isEqualTo(SayMode.STARTED);
        String workflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        assertThat(session.say(new UserInput("also compare with last year"))).isEqualTo(SayMode.JOINED);
        assertThat(session.untakenWords()).containsExactly("also compare with last year");
        mcp.slowRelease.countDown();
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow);

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        // 보탠 말은 그 도구 호출 다음의 LLM 호출에서 모델이 본다.
        assertThat(llm.requests).hasSize(3);
        assertThat(ScriptedLlm.lastUserText(llm.requests.get(2))).isEqualTo("also compare with last year");
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .anyMatch(i -> i instanceof Entry.UserMessage u && u.joined() && u.text().equals("also compare with last year"))
                .anyMatch(i -> i instanceof Entry.AgentMessage m && m.text().equals("answering: also compare with last year"));
        assertThat(log.of(OrchestratorEvent.WorkflowStarted.class)).hasSize(1);
    }

    @Test
    void theScreenOfWordsGoesToTheModelAheadOfThem_whetherTheyOpenATurnOrJoinOne_andStaysOutOfTheConversation() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("slow")
                .thenTool("call-1", "slow", Map.of())
                .then(req -> LlmResponse.ofText("done", "raw")));
        session.say(new UserInput("one", null, null, null, null, true, null, null, false, "[board]\n"));
        String workflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        session.say(new UserInput("two", null, null, null, null, true, null, null, false, "[map]\n"));
        assertThat(session.untakenWords()).containsExactly("two");
        mcp.slowRelease.countDown();
        workflowCompleted(workflow);

        assertThat(ScriptedLlm.lastUserText(llm.requests.get(0))).endsWith("[board]\none");
        assertThat(ScriptedLlm.lastUserText(llm.requests.get(2))).isEqualTo("[map]\ntwo");
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .filteredOn(Entry.UserMessage.class::isInstance).extracting(i -> ((Entry.UserMessage) i).text())
                .containsExactly("one", "two");
    }

    @Test
    void withdrawnWordsReachNeitherTheModelNorTheConversation_andTakenOnesAreNotWithdrawn() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("slow")
                .thenTool("call-1", "slow", Map.of())
                .then(req -> LlmResponse.ofText("answering: " + ScriptedLlm.lastUserText(req), "raw")));
        session.say(new UserInput("first question"));
        String workflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        for (String text : List.of("again", "stays", "again")) {
            assertThat(session.say(new UserInput(text))).isEqualTo(SayMode.JOINED);
        }

        assertThat(session.canWithdraw()).isTrue();
        assertThat(session.withdraw("again")).isTrue();
        assertThat(session.untakenWords()).as("the last of the same words goes").containsExactly("again", "stays");
        assertThat(session.withdraw("again")).isTrue();
        assertThat(session.withdraw("again")).isFalse();
        mcp.slowRelease.countDown();
        workflowCompleted(workflow);

        assertThat(ScriptedLlm.lastUserText(llm.requests.get(2))).isEqualTo("stays");
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .noneMatch(i -> i instanceof Entry.UserMessage u && u.text().equals("again"));
        assertThat(session.withdraw("stays")).as("taken").isFalse();
    }

    @Test
    void wordsNotTakenWhenTheTurnIsStoppedOpenTheNextTurnInTheOrderTheyWereSent() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("slow")
                .thenTool("call-1", "slow", Map.of())
                .thenText("the next answer"));
        session.say(new UserInput("first question"));
        String stopped = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        for (String text : List.of("by month", "and by region")) {
            assertThat(session.say(new UserInput(text))).isEqualTo(SayMode.JOINED);
        }

        session.interrupt();
        mcp.slowRelease.countDown();

        assertThat(((OrchestratorEvent.WorkflowCompleted) workflowCompleted(stopped)).status()).isEqualTo(WorkflowStatus.INTERRUPTED);
        OrchestratorEvent.WorkflowCompleted next = (OrchestratorEvent.WorkflowCompleted) log.await(
                e -> e instanceof OrchestratorEvent.WorkflowCompleted c && !c.workflowId().equals(stopped));
        assertThat(next.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).filteredOn(e -> e.entry() instanceof Entry.UserMessage)
                .extracting(e -> e.workflowId().equals(stopped) + " " + ((Entry.UserMessage) e.entry()).text())
                .containsExactly("true first question", "false by month", "false and by region");
        assertThat(log.of(OrchestratorEvent.Notice.class)).noneMatch(n -> n.message().contains("were not read"));
        assertThat(session.untakenWords()).isEmpty();
    }

    @Test
    void wordsNotTakenWhenTheTurnIsStoppedForGoodStayInTheConversationWithANotice() throws Exception {
        open(llm().thenLoad("slow").thenTool("call-1", "slow", Map.of()));
        session.say(new UserInput("first question"));
        String workflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(session.say(new UserInput("also compare with last year"))).isEqualTo(SayMode.JOINED);

        session.interruptOnly();
        mcp.slowRelease.countDown();

        assertThat(((OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow)).status()).isEqualTo(WorkflowStatus.INTERRUPTED);
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .filteredOn(i -> i instanceof Entry.UserMessage u && u.joined() && u.text().equals("also compare with last year"))
                .hasSize(1);
        assertThat(log.of(OrchestratorEvent.Notice.class)).anyMatch(n -> n.message().contains("were not read"));
        assertThat(session.untakenWords()).isEmpty();
    }

    @Test
    void aQuestionPausesTheSameWorkflowUntilAnswerAndTheWorkflowContinues() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("ask-1", "AskUserQuestion", Map.of("questions", List.of(Map.of("header", "Year",
                        "question", "Which year?", "options", List.of(Map.of("label", "2024"), Map.of("label", "2025"))))))
                .then(req -> LlmResponse.ofText("Using " + ScriptedLlm.toolResults(req).get(0), "raw")));

        session.say(new UserInput("show sales"));
        String workflow = onlyWorkflowId();
        Entry.Question question = (Entry.Question) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Question)).entry();

        assertThat(question.prompt()).isEqualTo("[Year] Which year?\n1) 2024\n2) 2025");
        assertThat(question.options()).containsExactly("2024", "2025");
        assertThat(question.questions()).singleElement().satisfies(q -> {
            assertThat(q.header()).isEqualTo("Year");
            assertThat(q.options()).extracting(UserQuestion.Option::label).containsExactly("2024", "2025");
        });
        Thread.sleep(300);
        assertThat(log.of(OrchestratorEvent.WorkflowCompleted.class)).isEmpty();
        assertThat(llm.requests).hasSize(1);

        session.answer(question.id(), new Answer(List.of("2025"), null));
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow);

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(log.of(OrchestratorEvent.WorkflowStarted.class)).hasSize(1);
        assertThat(llm.requests.get(1).getMessages()).anyMatch(m -> "tool".equals(m.getRole())
                && m.getContent().contains("2025"));
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .anyMatch(i -> i instanceof Entry.AgentMessage m && m.text().startsWith("Using selected: 2025"));
        assertThatThrownBy(() -> session.answer("nope", Answer.ofText("x"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMessageSentWhileAQuestionWaitsIsNewWordsAndTheCardStaysOpen() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("ask-1", "AskUserQuestion", Map.of("questions",
                        List.of(Map.of("header", "Year", "question", "Which year?"))))
                .then(req -> LlmResponse.ofText("Heard " + ScriptedLlm.lastUserText(req), "raw")));

        session.say(new UserInput("show sales"));
        String workflow = onlyWorkflowId();
        log.await(e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Question);

        assertThat(session.say(new UserInput("how many stores?"))).isEqualTo(SayMode.JOINED);

        assertThat(((OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow)).status())
                .isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(llm.requests).hasSize(2);
        assertThat(ScriptedLlm.toolResults(llm.requests.get(1))).containsExactly(Answer.NOT_YET);
        assertThat(ScriptedLlm.lastUserText(llm.requests.get(1))).isEqualTo("how many stores?");
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .anyMatch(i -> i instanceof Entry.UserMessage u && u.joined() && u.text().equals("how many stores?"))
                .anyMatch(i -> i instanceof Entry.Question q && q.answer() == null && q.async());
        assertThat(log.of(OrchestratorEvent.WorkflowStarted.class)).hasSize(1);
    }

    @Test
    void interruptEndsTheWorkflowAsInterruptedAndTheNextSayStartsANewWorkflow() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("slow")
                .thenTool("call-1", "slow", Map.of())
                .thenText("second turn answer"));

        session.say(new UserInput("long job"));
        String firstWorkflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        session.interrupt();
        OrchestratorEvent.WorkflowCompleted interrupted = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(firstWorkflow);
        assertThat(interrupted.status()).isEqualTo(WorkflowStatus.INTERRUPTED);

        assertThat(session.say(new UserInput("try again"))).isEqualTo(SayMode.STARTED);
        OrchestratorEvent.WorkflowStarted second = log.of(OrchestratorEvent.WorkflowStarted.class).stream()
                .filter(t -> !t.workflowId().equals(firstWorkflow)).findFirst()
                .orElseGet(() -> {
                    try {
                        return (OrchestratorEvent.WorkflowStarted) log.await(e -> e instanceof OrchestratorEvent.WorkflowStarted t
                                && !t.workflowId().equals(firstWorkflow));
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                });
        assertThat(((OrchestratorEvent.WorkflowCompleted) workflowCompleted(second.workflowId())).status())
                .isEqualTo(WorkflowStatus.COMPLETED);
        // 중지된 호출에도 결과가 채워져 있어 다음 턴의 요청 이력에서 tool_call 짝이 맞는다.
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2))).hasSize(2).last().asString()
                .contains("INTERRUPTED");
    }

    @Test
    void interruptWhileTheModelIsAnsweringStopsTheCallWithoutWaitingForIt() throws Exception {
        CompletableFuture<Void> modelCalled = new CompletableFuture<>();
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)) {
            @Override
            public CompletableFuture<LlmResponse> callLLM(String nodeName,
                    com.daquv.quviagent.llm.dto.LlmRequest request, String generationId, String workflowId) {
                CompletableFuture<LlmResponse> hanging = new CompletableFuture<>();
                LlmAbortScope.current().onAbort(() -> hanging.completeExceptionally(
                        new LlmCancelledException("aborted", "scripted")));
                modelCalled.complete(null);
                return hanging;
            }
        };
        open(llm);

        session.say(new UserInput("question"));
        String workflow = onlyWorkflowId();
        modelCalled.get(20, java.util.concurrent.TimeUnit.SECONDS);
        session.interrupt();

        assertThat(((OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow)).status()).isEqualTo(WorkflowStatus.INTERRUPTED);
    }

    @Test
    void unknownToolNamesAndUnknownInputsAreHandledWithoutFailingTheWorkflow() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("odd")
                .then(req -> LlmResponse.ofToolCalls(List.of(
                        com.daquv.quviagent.llm.dto.ToolCall.builder().id("c1").name("no_such_tool")
                                .arguments(Map.of()).build(),
                        com.daquv.quviagent.llm.dto.ToolCall.builder().id("c2").name("odd")
                                .arguments(Map.of()).build()), null, "raw"))
                .then(req -> LlmResponse.ofText("recovered", "raw")));

        session.say(new UserInput("go"));
        String workflow = onlyWorkflowId();
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow);

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        List<String> results = ScriptedLlm.toolResults(llm.requests.get(2));
        // 모르는 도구 이름 → 실행기까지 가지 않고 모델이 다시 고르게 하는 응답
        assertThat(results.get(1)).startsWith("{\"success\":false").contains("TOOL_NOT_AVAILABLE");
        // 모르는 content 블록 종류 → 바이너리를 싣지 않는 자리표시. 뒤의 글 블록은 그대로 온다.
        assertThat(results.get(2)).isEqualTo("[HOLOGRAM x/y, 3 bytes]\nafter the odd block");
        assertThat(mcp.calls).extracting(FakeMcpServer.Call::tool).containsExactly("odd");
        // 실패한 호출은 끝 이벤트에 오류 코드를 싣는다 — 사후에 이유를 따라가는 열쇠다.
        Entry.ToolCall refused = log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.ToolCall.class::isInstance).map(Entry.ToolCall.class::cast)
                .filter(c -> c.name().equals("no_such_tool")).findFirst().orElseThrow();
        assertThat(refused.state()).isEqualTo("failed");
        assertThat(refused.errorCode()).isEqualTo("TOOL_NOT_AVAILABLE");
    }

    @Test
    void unknownStreamChunksSurfaceAsDebugNoticesAndTextChunksStreamAsDeltas() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(true, null, 1000));
        llm.streamChunks = List.of(StreamChunk.text("Hel"), StreamChunk.builder().type(null).build(),
                StreamChunk.text("lo"), StreamChunk.done());
        open(llm).thenText("Hello");

        session.say(new UserInput("hi"));
        String workflow = onlyWorkflowId();
        workflowCompleted(workflow);

        assertThat(log.of(OrchestratorEvent.MessageDelta.class)).extracting(OrchestratorEvent.MessageDelta::delta)
                .containsExactly("Hel", "lo");
        assertThat(log.of(OrchestratorEvent.Notice.class)).anyMatch(n -> n.level().equals("debug"));
        // 스트리밍으로 시작한 항목은 같은 id 로 끝난다.
        String streamedId = log.of(OrchestratorEvent.EntryStarted.class).stream().map(OrchestratorEvent.EntryStarted::entry)
                .filter(Entry.AgentMessage.class::isInstance).map(Entry::id).findFirst().orElseThrow();
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .anyMatch(i -> i instanceof Entry.AgentMessage m && m.id().equals(streamedId) && m.text().equals("Hello"));
    }

    @Test
    void aFailingModelEndsTheWorkflowAsFailedAndTheSessionStaysUsable() throws Exception {
        open(llm()
                .then(req -> {
                    throw new IllegalStateException("provider exploded");
                })
                .thenText("fine now"));

        session.say(new UserInput("one"));
        String firstWorkflow = onlyWorkflowId();
        OrchestratorEvent.WorkflowCompleted failed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(firstWorkflow);
        assertThat(failed.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(failed.error()).startsWith("LLM (").doesNotContain("provider exploded");
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .filteredOn(Entry.Failure.class::isInstance).singleElement()
                .satisfies(f -> assertThat(((Entry.Failure) f).reason()).isEqualTo("other"));

        assertThat(session.say(new UserInput("two"))).isEqualTo(SayMode.STARTED);
        OrchestratorEvent second = log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted c
                && c.status() == WorkflowStatus.COMPLETED);
        assertThat(second).isNotNull();
    }

    // 붙은 서버가 목록을 내지 못하면 그 서버가 붙지 않은 것과 같다 — 턴은 내장 도구만으로 끝나고, 어느 서버가 왜 빠졌는지 알린다.
    @Test
    void whenTheToolListCannotBeReadTheWorkflowGoesOnWithoutThatServersToolsAndSaysSo() throws Exception {
        mcp.close();
        ScriptedLlm llm = open(llm().thenText("answered without the server"));

        session.say(new UserInput("hello"));
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) log.await(
                e -> e instanceof OrchestratorEvent.WorkflowCompleted);

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(llm.requests.get(0).getTools()).extracting(t -> t.getName())
                .containsExactlyInAnyOrder("AskUserQuestion", "LoadTools", "delegate");
        assertThat(log.of(OrchestratorEvent.Notice.class)).noneMatch(n -> n.level().equals("error"));
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .filteredOn(Entry.Failure.class::isInstance).singleElement()
                .isEqualTo(new Entry.Failure(((Entry.Failure) failureOf(log)).id(), "mcp", mcp.address().getHost(),
                        "connection", null, true));
    }

    @Test
    void whenTheMeasuredInputReachesTheBudgetEarlierToolExchangesAreFoldedIntoASummaryBeforeTheNextCall()
            throws Exception {
        // 창 1100 − 출력 100 = 1000, 임계 0.8 → 800 토큰
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, 1100, 100)).thenLoad("lookup");
        for (int i = 1; i <= 3; i++) {
            String id = "call-" + i;
            // 마지막 교환에서만 임계에 닿는다 — 앞에서 접으면 펼친 증거(LoadTools 결과)도 접혀 lookup 이 다시 미뤄진다.
            int input = i == 3 ? 900 : 100;
            llm.then(req -> ScriptedLlm.withUsage(LlmResponse.ofToolCalls(List.of(
                    com.daquv.quviagent.llm.dto.ToolCall.builder().id(id).name("lookup")
                            .arguments(Map.of("q", id)).build()), null, "raw"), input));
        }
        llm.thenText("done");
        open(llm);

        session.say(new UserInput("dig into it"));
        String workflow = onlyWorkflowId();
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow);

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .anyMatch(i -> i instanceof Entry.Compaction c && c.afterMessages() < c.beforeMessages()
                        && c.summary().contains("folded earlier work"));
        List<com.daquv.quviagent.llm.dto.LlmRequest> modelCalls = llm.requests.stream()
                .filter(r -> !ScriptedLlm.isSummary(r)).toList();
        assertThat(modelCalls).hasSize(5);
        assertThat(modelCalls.get(4).getMessages().get(0).getContent())
                .startsWith(com.daquv.quviagent.runtime.compaction.ContextCompactor.MID_TURN_SUMMARY_HEADER);
        // 가장 최근 도구 교환은 접히지 않고 남는다
        assertThat(ScriptedLlm.toolResults(modelCalls.get(4))).contains("result for call-3");
    }

    private static NativeLoopSettings toolLimits(Duration timeout, Duration progressInterval) {
        return new NativeLoopSettings(40, 0.8, new ToolSupervisor.Limits(timeout, progressInterval));
    }

    private Entry.ToolCall completedToolCall() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.ToolCall.class::isInstance).map(Entry.ToolCall.class::cast)
                .filter(c -> !"LoadTools".equals(c.name())).findFirst().orElseThrow();
    }

    @Test
    void aRunningToolCallShowsItsStartAndAnAliveSignalWithGrowingElapsedTimeUntilItEnds() throws Exception {
        open(llm().thenLoad("slow").thenTool("call-1", "slow", Map.of()).thenText("done"),
                toolLimits(Duration.ZERO, Duration.ofMillis(100)));

        session.say(new UserInput("long job"));
        String workflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        log.await(e -> e instanceof OrchestratorEvent.ToolProgress p && p.elapsedMillis() >= 250);
        mcp.slowRelease.countDown();
        workflowCompleted(workflow);

        Entry.ToolCall started = log.of(OrchestratorEvent.EntryStarted.class).stream().map(OrchestratorEvent.EntryStarted::entry)
                .filter(Entry.ToolCall.class::isInstance).map(Entry.ToolCall.class::cast)
                .filter(c -> !"LoadTools".equals(c.name())).findFirst().orElseThrow();
        assertThat(started.startedAt()).isNotNull();
        List<OrchestratorEvent.ToolProgress> progress = log.of(OrchestratorEvent.ToolProgress.class);
        assertThat(progress).allMatch(p -> p.nodeId().equals("call-1") && p.workflowId().equals(workflow));
        assertThat(progress).extracting(OrchestratorEvent.ToolProgress::elapsedMillis).isSorted();
        assertThat(completedToolCall().state()).isEqualTo("completed");
        assertThat(completedToolCall().stopReason()).isNull();
    }

    @Test
    void stoppingOneToolCallHandsTheModelAStoppedByPersonResultAndTheSameWorkflowContinues() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("slow")
                .thenTool("call-1", "slow", Map.of())
                .then(req -> LlmResponse.ofText("without it: " + ScriptedLlm.toolResults(req).get(1), "raw")),
                toolLimits(Duration.ZERO, Duration.ofMillis(100)));

        session.say(new UserInput("long job"));
        String workflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        log.await(e -> e instanceof OrchestratorEvent.ToolProgress);

        assertThat(session.interruptTool("no-such-call")).isFalse();
        assertThat(session.interruptTool("call-1")).isTrue();
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow);

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(log.of(OrchestratorEvent.WorkflowStarted.class)).hasSize(1);
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2))).hasSize(2).last().asString()
                .contains("STOPPED_BY_PERSON").contains("A person stopped");
        Entry.ToolCall done = completedToolCall();
        assertThat(done.state()).isEqualTo("failed");
        assertThat(done.stopReason()).isEqualTo("person");
        // 끊은 뒤에는 그 호출이 없으니 다시 끊을 수 없고, 신호도 더 나오지 않는다.
        assertThat(session.interruptTool("call-1")).isFalse();
        int signals = log.of(OrchestratorEvent.ToolProgress.class).size();
        Thread.sleep(300);
        assertThat(log.of(OrchestratorEvent.ToolProgress.class)).hasSize(signals);
    }

    @Test
    void aToolCallThatReachesTheTimeLimitIsStoppedAndShownToThePersonInsteadOfDyingSilently() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenLoad("slow")
                .thenTool("call-1", "slow", Map.of())
                .then(req -> LlmResponse.ofText("gave up", "raw")),
                toolLimits(Duration.ofMillis(300), Duration.ofMillis(100)));

        session.say(new UserInput("long job"));
        String workflow = onlyWorkflowId();
        OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow);

        assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2))).hasSize(2).last().asString().contains("TOOL_TIMEOUT");
        Entry.ToolCall done = completedToolCall();
        assertThat(done.state()).isEqualTo("failed");
        assertThat(done.stopReason()).isEqualTo("timeout");
        assertThat(log.of(OrchestratorEvent.Notice.class)).anyMatch(n -> n.level().equals("warn")
                && n.message().contains("slow") && n.message().contains("time limit"));
    }

    @Test
    void aWorkflowStopWhileAToolIsRunningEndsTheWorkflowAtOnceWithoutBlamingAPersonStopOrTheLimit() throws Exception {
        open(llm().thenLoad("slow").thenTool("call-1", "slow", Map.of()), toolLimits(Duration.ofMinutes(10), Duration.ofMillis(100)));

        session.say(new UserInput("long job"));
        String workflow = onlyWorkflowId();
        assertThat(mcp.slowStarted.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        long before = System.nanoTime();
        session.interrupt();

        assertThat(((OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow)).status()).isEqualTo(WorkflowStatus.INTERRUPTED);
        assertThat(System.nanoTime() - before).isLessThan(Duration.ofSeconds(5).toNanos());
        Entry.ToolCall done = completedToolCall();
        assertThat(done.state()).isEqualTo("failed");
        assertThat(done.stopReason()).isNull();
    }

    @Test
    void aQuestionWaitingForAPersonIsNotCutByTheToolTimeLimit() throws Exception {
        ScriptedLlm llm = open(llm()
                .thenTool("ask-1", "AskUserQuestion", Map.of("questions",
                        List.of(Map.of("header", "Year", "question", "Which year?"))))
                .then(req -> LlmResponse.ofText("Using " + ScriptedLlm.toolResults(req).get(0), "raw")),
                toolLimits(Duration.ofMillis(200), Duration.ofMillis(100)));

        session.say(new UserInput("show sales"));
        String workflow = onlyWorkflowId();
        Entry.Question question = (Entry.Question) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Question)).entry();
        Thread.sleep(600);
        assertThat(log.of(OrchestratorEvent.WorkflowCompleted.class)).isEmpty();
        assertThat(session.interruptTool(question.id())).isFalse();

        session.answer(question.id(), new Answer(List.of("2025"), null));

        assertThat(((OrchestratorEvent.WorkflowCompleted) workflowCompleted(workflow)).status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(log.of(OrchestratorEvent.ToolProgress.class)).isEmpty();
    }
}
