package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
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
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.Relay;

/**
 * invariant — a tool quvi lists for the screen only (its visibility leaves out the model) is not in the model's tool
 * list, and a model that calls it by name anyway is told there is no such tool without quvi being called; a tool
 * that says nothing about who sees it stays offered.
 */
class NativeLoopScreenToolsTest {

    private static final Map<String, Object> SCHEMA = Map.of("type", "object",
            "properties", Map.of("sql", Map.of("type", "string")));

    private final List<String> served = new ArrayList<>();
    private OrchestratorSession session;
    private EventLog log;

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    private final McpClient server = new McpClient() {
        public List<McpToolSpec> listTools() {
            return List.of(new McpToolSpec("lookup", "no word on visibility", SCHEMA),
                    new McpToolSpec("both", "model and screen", SCHEMA, List.of("model", "app")),
                    new McpToolSpec("PeekRows", "screen only", SCHEMA, List.of("app")),
                    new McpToolSpec("VisibleToNone", "visible to no one", SCHEMA, List.of()));
        }

        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            served.add(toolName);
            return new McpCallResult.Done("served " + toolName);
        }
    };

    private ScriptedLlm run(ScriptedLlm llm) throws Exception {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(), entry -> server)
                .open(new OpenRequest("conv-screen", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(URI.create("http://mcp.example/mcp"), () -> "tok"), CredentialSource.none(),
                        SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("go"));
        log.await(e -> !log.of(OrchestratorEvent.WorkflowCompleted.class).isEmpty());
        return llm;
    }

    @Test
    void aScreenOnlyToolIsNotOfferedAndCallingItByNameNeverReachesQuvi() throws Exception {
        // MCP 도구는 이름만 서고 펼친 뒤에 부른다 — 화면만 쓰는 도구는 이름도 서지 않아 펼칠 수 없고, 불러도 서버에 닿지 않는다.
        ScriptedLlm llm = run(new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenLoad("lookup", "both")
                .thenTools(ScriptedLlm.call("c1", "PeekRows", Map.of("sql", "SELECT 1")),
                        ScriptedLlm.call("c2", "VisibleToNone", Map.of("sql", "SELECT 1")),
                        ScriptedLlm.call("c3", "lookup", Map.of("sql", "SELECT 1")),
                        ScriptedLlm.call("c4", "both", Map.of("sql", "SELECT 1")))
                .thenText("done"));

        assertThat(llm.requests.get(0).getSystemPrompt()).contains("lookup", "both")
                .doesNotContain("PeekRows", "VisibleToNone");
        assertThat(ScriptedLlm.linkedTools(llm.requests.get(1))).contains("lookup", "both")
                .doesNotContain("PeekRows", "VisibleToNone");
        List<String> results = ScriptedLlm.toolResults(llm.requests.get(2));
        assertThat(results.get(1)).contains("TOOL_NOT_AVAILABLE");
        assertThat(results.get(2)).contains("TOOL_NOT_AVAILABLE");
        assertThat(results.get(3)).contains("served lookup");
        assertThat(results.get(4)).contains("served both");
        assertThat(served).containsExactly("lookup", "both");
    }
}
