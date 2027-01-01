package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;

/**
 * invariant — a turn whose person has no grant for the attached MCP server ends with the consent link as its answer: the
 * model is not asked to answer without that server, and nothing reaches the server. A grant lost in the middle of a turn
 * ends the turn the same way at the call that needed it, not as a tool result the model reads on.
 *
 * Rule: PID-I5
 */
class ConsentEndsTheTurnTest {

    private static final String TOKEN = "grant-token-1";
    private static final String LINK = "https://quring.example/api/mcp-oauth/authorize?ticket=t1";

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private final AtomicBoolean granted = new AtomicBoolean();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup");
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private void open(ScriptedLlm llm) {
        Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-14T00:00:00Z")), e -> { });
        McpEntry entry = new McpEntry(mcp.address(), () -> {
            if (!granted.get()) {
                throw new McpConsentRequired(mcp.address().getHost(), LINK);
            }
            return TOKEN;
        });
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay,
                e -> HttpMcpClient.stateless(e.address(), e.token()))
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(), entry,
                        CredentialSource.none(), SandboxTier.TIER_0, "owner-1"));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private OrchestratorEvent.WorkflowCompleted ask(String text) throws InterruptedException {
        session.say(new UserInput(text));
        log.await(e -> !log.of(OrchestratorEvent.WorkflowCompleted.class).isEmpty());
        return log.of(OrchestratorEvent.WorkflowCompleted.class).get(0);
    }

    private List<String> answers() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream()
                .filter(c -> c.entry() instanceof Entry.AgentMessage)
                .map(c -> ((Entry.AgentMessage) c.entry()).text()).toList();
    }

    @Test
    void withNoGrantTheTurnAnswersWithTheConsentLinkAndNeitherTheModelNorTheServerIsCalled() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("made up without data");
        open(llm);

        OrchestratorEvent.WorkflowCompleted done = ask("sales by month");

        assertThat(done.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answers()).singleElement().satisfies(a -> assertThat(a).contains(LINK).contains("계정 연결"));
        assertThat(llm.requests).isEmpty();
        assertThat(mcp.methods).isEmpty();
    }

    @Test
    void aGrantLostInTheTurnEndsItAtTheCallThatNeededIt() throws Exception {
        granted.set(true);
        // 서버의 도구는 이름만 서고 펼친 뒤에 부른다 — 펼치는 데는 서버가 들지 않으니 동의를 잃는 것은 부르는 호출에서다.
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenLoad("lookup")
                .then(request -> {
                    granted.set(false);
                    return LlmResponse.ofToolCalls(List.of(ToolCall.builder().id("c1").name("lookup")
                            .arguments(Map.of("q", "x")).build()), null, "raw");
                })
                .thenText("made up without data");
        open(llm);

        OrchestratorEvent.WorkflowCompleted done = ask("sales by month");

        assertThat(done.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answers()).last().satisfies(a -> assertThat(a).contains(LINK));
        assertThat(llm.requests).as("the model does not read the link as a tool result").hasSize(2);
        assertThat(mcp.methods).doesNotContain("tools/call");
    }
}
