package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.relay.ToolRules;

/**
 * invariant — the Orchestrator's memory and skill tools (ListContexts, GetContext, AddContext, EditContext,
 * DeleteContext) are built-ins: listed by name under one group until expanded, standing in front of a data server's tool
 * of the same name, and a tool the Groups turn off turns any of them off like any other tool.
 *
 * Rule: ACC-C19, AGH-I27
 */
class OrchestratorContextToolsOfferTest {

    private static final List<String> TOOLS = List.of("ListContexts", "GetContext", "AddContext", "EditContext",
            "DeleteContext");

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

    private LlmRequest firstRequest(ToolRules rules) throws InterruptedException {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("ok");
        TestClock clock = new TestClock(Instant.parse("2026-12-16T00:00:00Z"));
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock)
                .withContextEdits(mock(OrchestratorContextEdits.class))
                .withToolRules((person, universe) -> rules)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "t"), CredentialSource.none(), SandboxTier.TIER_0, "ann"));
        log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("hi"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
        return llm.requests.get(0);
    }

    // LoadTools 의 enum 이 이 루프가 미룬 도구의 이름이다.
    @SuppressWarnings("unchecked")
    private static List<String> deferred(LlmRequest request) {
        ToolDefinition load = request.getTools().stream().filter(d -> d.getName().equals("LoadTools")).findFirst()
                .orElseThrow();
        Map<String, Object> properties = (Map<String, Object>) load.getParameters().get("properties");
        Map<String, Object> names = (Map<String, Object>) properties.get("names");
        return (List<String>) ((Map<String, Object>) names.get("items")).get("enum");
    }

    @Test
    void theToolsAreListedUnderOneGroup_andShadowADataServersToolOfTheSameName() throws Exception {
        mcp.advertised = List.of("AskData", "EditContext");

        LlmRequest request = firstRequest(ToolRules.NONE);

        assertThat(deferred(request)).containsAll(TOOLS);
        assertThat(deferred(request).stream().filter("EditContext"::equals)).hasSize(1);
        assertThat(request.getSystemPrompt()).contains("- Context editing: ListContexts, GetContext, AddContext, "
                + "EditContext, DeleteContext — When viewing or changing the Memory and Skills");
    }

    @Test
    void aGroupTurnsThemOff() throws Exception {
        mcp.advertised = List.of("AskData");

        LlmRequest request = firstRequest(new ToolRules(
                Set.of("AddContext", "EditContext", "DeleteContext"), Set.of()));

        assertThat(deferred(request)).contains("ListContexts", "GetContext")
                .doesNotContain("AddContext", "EditContext", "DeleteContext");
        assertThat(request.getTools()).extracting(ToolDefinition::getName)
                .doesNotContain("AddContext", "EditContext", "DeleteContext");
    }
}
