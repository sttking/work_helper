package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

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
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpPcUnreached;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — a server the person has not consented to is named to the model, and warned to the person, only on the turns
 * where it is left out: the Semantic Context read once and reused for its {@code ttlMs} never carries that note, so a turn
 * after the person consents does not tell the model that tools it has are missing. A server only a PC can reach, left out
 * while the PC cannot, is named the same way.
 *
 * Rule: AGH-I29
 */
class PartialConsentPromptTest {

    private static final String LINK = "https://quring.example/api/mcp-oauth/authorize?ticket=t1";

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private final AtomicReference<List<McpConsentRequired>> pending = new AtomicReference<>(List.of());
    private final AtomicReference<List<McpPcUnreached>> away = new AtomicReference<>(List.of());

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup");
        mcp.discoverResult = JsonMappers.DEFAULT.writeValueAsString(Map.of("capabilities", Map.of("tools", Map.of()),
                "instructions", "Ask data with lookup.", "ttlMs", 600_000));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    // 서버 둘을 붙인 McpServerSet 대신 consentPending() 만 바꾼 한 서버 — 어댑터가 그 목록을 턴마다 읽는지를 본다.
    private McpClient clientOf(McpEntry entry) {
        McpClient real = HttpMcpClient.stateless(entry.address(), entry.token());
        return (McpClient) Proxy.newProxyInstance(McpClient.class.getClassLoader(), new Class<?>[] {McpClient.class},
                (proxy, method, args) -> {
                    try {
                        return switch (method.getName()) {
                            case "consentPending" -> pending.get();
                            case "pcUnreached" -> away.get();
                            default -> method.invoke(real, args);
                        };
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private void open(ScriptedLlm llm) {
        Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-14T00:00:00Z")), e -> { });
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay, this::clientOf)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "token-1"), CredentialSource.none(), SandboxTier.TIER_0,
                        "owner-1"));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private void turn(String text, int nth) throws InterruptedException {
        session.say(new UserInput(text));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() >= nth);
    }

    @Test
    void theNoteNamesTheServerOnlyOnTheTurnsItIsLeftOut_whateverTheContextCacheHolds() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("a").thenText("b");
        open(llm);

        pending.set(List.of(new McpConsentRequired("tickets", LINK)));
        turn("first", 1);
        pending.set(List.of());
        turn("second", 2);

        String first = llm.requests.get(0).getSystemPrompt();
        String second = llm.requests.get(1).getSystemPrompt();
        assertThat(first).contains("Ask data with lookup.").contains("when the question does not need it: tickets");
        assertThat(second).contains("Ask data with lookup.").doesNotContain("has not connected");
        assertThat(mcp.methods.stream().filter("server/discover"::equals).count())
                .as("the second turn reused the context read for the first").isEqualTo(1);
        assertThat(log.of(OrchestratorEvent.Notice.class)).filteredOn(n -> n.message().contains(LINK)).hasSize(1);
    }

    @Test
    void aServerThePcCannotReachIsNamedToTheModelWithItsReasonAndToThePersonUnlessTheSwitchIsJustOff() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("a").thenText("b").thenText("c");
        open(llm);

        away.set(List.of(new McpPcUnreached("tickets", new PcRouteUnavailable(PcRouteUnavailable.Reason.SWITCH_OFF))));
        turn("first", 1);
        assertThat(llm.requests.get(0).getSystemPrompt()).contains("- tickets: ", "is off");
        assertThat(log.of(OrchestratorEvent.Notice.class)).isEmpty();

        away.set(List.of(new McpPcUnreached("tickets", new PcRouteUnavailable(PcRouteUnavailable.Reason.NOT_LINKED))));
        turn("second", 2);
        assertThat(llm.requests.get(1).getSystemPrompt()).contains("- tickets: ", "is not linked");
        assertThat(log.of(OrchestratorEvent.Notice.class)).singleElement()
                .satisfies(n -> assertThat(n.message()).contains("'tickets'", "데스크톱 앱이 연결돼 있지 않습니다"));

        away.set(List.of());
        turn("third", 3);
        assertThat(llm.requests.get(2).getSystemPrompt()).doesNotContain("person's PC");
    }
}
