package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.store.SessionStore;

/**
 * boundary — 자체 루프의 대화 기록은 DB 에 있다: 세션을 닫고 같은 세션 이름으로 다시 열면 모델이 받는 메시지가 이어 말하던 때와
 * 같고, 구독자가 본 항목은 그때 이미 DB 에 있다. 스크립트된 LLM 스텁과 가짜 MCP 서버(실제 HTTP)를 쓴다.
 */
@SpringBootTest
class SessionRestoreTest {

    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    private FakeMcpServer mcp;
    private final List<OrchestratorSession> sessions = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
        mcp.close();
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    // 도구를 펼친 다음 thinking 서명과 함께 그 도구를 부르고, 도구 결과를 받으면 답하고, 다음 턴도 답한다.
    private static ScriptedLlm scripted() {
        return llm()
                .thenLoad("lookup")
                .then(req -> {
                    LlmResponse r = LlmResponse.ofToolCalls(List.of(
                            ToolCall.builder().id("call-1").name("lookup").arguments(Map.of("q", "revenue")).build()),
                            "checking", "raw");
                    r.setThinking("I should look it up");
                    r.setThinkingSignature("sig==");
                    return r;
                })
                .then(req -> LlmResponse.ofText("Revenue is 42.", "raw"))
                .thenText("Second answer.");
    }

    private OrchestratorSession open(ScriptedLlm llm, String sessionId, String sessionName, EventCollector events) {
        Relay relay = new Relay();
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay,
                entry -> com.daquv.quviagent.mcp.HttpMcpClient.stateless(entry.address(), entry.token()),
                Clock.systemUTC(), store);
        OrchestratorSession session = adapter.open(new OpenRequest(sessionId,
                Optional.ofNullable(sessionName), TurnSetup.NONE, Workspace.none(),
                new McpEntry(mcp.address(), () -> "human-token"), CredentialSource.none(), SandboxTier.TIER_0));
        session.events().subscribe(events);
        sessions.add(session);
        return session;
    }

    private static void workflow(OrchestratorSession session, EventCollector events, String text, int completedWorkflows)
            throws InterruptedException {
        session.say(new UserInput(text));
        events.awaitCompleted(completedWorkflows);
    }

    private static List<LlmMessage> lastRequest(ScriptedLlm llm) {
        LlmRequest last = llm.requests.get(llm.requests.size() - 1);
        return last.getMessages();
    }

    @Test
    void reopeningWithTheSameSessionNameGivesTheModelTheSameMessagesAsNeverClosing() throws Exception {
        // 닫지 않고 두 턴을 이어 말한 대화가 두 번째 턴에서 모델에 보낸 메시지.
        ScriptedLlm uninterrupted = scripted();
        EventCollector events = new EventCollector();
        OrchestratorSession whole = open(uninterrupted, "conv-" + id(), null, events);
        workflow(whole, events, "what is the revenue?", 1);
        workflow(whole, events, "and next year?", 2);
        List<LlmMessage> expected = lastRequest(uninterrupted);

        // 첫 턴 뒤에 세션을 닫고 같은 세션 이름으로 새 세션을 열어 두 번째 턴을 말한 대화.
        String conversation = "conv-" + id();
        ScriptedLlm firstLife = scripted();
        EventCollector firstEvents = new EventCollector();
        OrchestratorSession first = open(firstLife, conversation, null, firstEvents);
        workflow(first, firstEvents, "what is the revenue?", 1);
        String sessionName = first.orchestratorSessionId();
        first.close();

        ScriptedLlm secondLife = llm().thenText("Second answer.");
        EventCollector secondEvents = new EventCollector();
        OrchestratorSession second = open(secondLife, conversation, sessionName, secondEvents);
        assertThat(second.orchestratorSessionId()).isEqualTo(sessionName);
        workflow(second, secondEvents, "and next year?", 1);

        assertThat(lastRequest(secondLife)).isEqualTo(expected);
        assertThat(lastRequest(secondLife)).anySatisfy(m -> assertThat(m.getThinkingSignature()).isEqualTo("sig=="));
        assertThat(lastRequest(secondLife)).hasSize(7);
    }

    @Test
    void everyEntryASubscriberSeesIsAlreadyInTheDatabase() throws Exception {
        List<String> missing = new CopyOnWriteArrayList<>();
        ScriptedLlm llm = scripted();
        EventCollector events = new EventCollector() {
            @Override
            public void onNext(OrchestratorEvent event) {
                // 구독자는 이벤트를 낸 스레드에서 불리므로 이 시점의 DB 가 구독자가 본 것이다.
                Entry entry = null;
                if (event instanceof OrchestratorEvent.EntryStarted s) {
                    entry = s.entry();
                } else if (event instanceof OrchestratorEvent.EntryCompleted c) {
                    entry = c.entry();
                }
                if (entry != null) {
                    // 말은 그 Workflow 의 글로, 단계는 Node 로 있다.
                    Integer rows = entry instanceof Entry.Message
                            ? jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = "
                                    + "'workflow' AND entity_id = ? AND field_name = ? AND seq = 0", Integer.class,
                                    event.workflowId(), entry.id())
                            : jdbc.queryForObject("SELECT COUNT(*) FROM quring_node WHERE workflow_id = ? "
                                    + "AND source_id = ?", Integer.class, event.workflowId(), entry.id());
                    if (rows == null || rows != 1) {
                        missing.add(event.getClass().getSimpleName() + " " + entry.id());
                    }
                }
                super.onNext(event);
            }
        };
        OrchestratorSession session = open(llm, "conv-" + id(), null, events);
        workflow(session, events, "what is the revenue?", 1);

        assertThat(events.entries()).isNotEmpty();
        assertThat(missing).isEmpty();
    }

    @Test
    void aToolCallStillRunningIsAlreadyInTheDatabaseAndClosesWithItsTimes() throws Exception {
        // incident: 열린 턴의 도구 호출은 턴이 끝나야 기록돼 도는 도구가 몇 번 불렸는지 사후에도 볼 수 없었다 (#10461).
        ScriptedLlm llm = llm()
                .thenLoad("slow")
                .thenTool("call-slow", "slow", Map.of())
                .thenText("done");
        EventCollector events = new EventCollector();
        OrchestratorSession session = open(llm, "conv-" + id(), null, events);
        session.say(new UserInput("wait for it"));

        assertThat(mcp.slowStarted.await(20, TimeUnit.SECONDS)).isTrue();
        String workflowId = events.of(OrchestratorEvent.WorkflowStarted.class).get(0).workflowId();
        // 도구는 아직 돈다 — 턴은 열려 있고 항목 행은 running 으로 DB 에 있다.
        assertThat(events.of(OrchestratorEvent.WorkflowCompleted.class)).isEmpty();
        assertThat(jdbc.queryForList("SELECT node_status FROM quring_node WHERE workflow_id = ? AND node_name = 'toolCall'"
                + " AND source_id = 'call-slow'",
                String.class, workflowId)).containsExactly("running");

        mcp.slowRelease.countDown();
        events.awaitCompleted(1);
        assertThat(jdbc.queryForList("SELECT node_status FROM quring_node WHERE workflow_id = ? AND node_name = 'toolCall'"
                + " AND source_id = 'call-slow'",
                String.class, workflowId)).containsExactly("completed");
        Entry.ToolCall done = events.of(OrchestratorEvent.EntryCompleted.class).stream()
                .map(OrchestratorEvent.EntryCompleted::entry).filter(Entry.ToolCall.class::isInstance)
                .map(Entry.ToolCall.class::cast).filter(c -> "slow".equals(c.name())).findFirst().orElseThrow();
        assertThat(done.startedAt()).isNotNull();
        assertThat(done.endedAt()).isAfterOrEqualTo(done.startedAt());
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    // 이벤트를 모으고 끝난 턴을 센다.
    static class EventCollector extends EventLog {
        private final Function<OrchestratorEvent, Boolean> isEntry = e -> e instanceof OrchestratorEvent.EntryStarted
                || e instanceof OrchestratorEvent.EntryCompleted;

        List<OrchestratorEvent> entries() {
            return events.stream().filter(isEntry::apply).toList();
        }

        void awaitCompleted(int count) throws InterruptedException {
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (System.nanoTime() < deadline) {
                if (of(OrchestratorEvent.WorkflowCompleted.class).size() >= count) {
                    return;
                }
                Thread.sleep(10);
            }
            throw new AssertionError("turn " + count + " did not complete; got: " + events);
        }
    }
}
