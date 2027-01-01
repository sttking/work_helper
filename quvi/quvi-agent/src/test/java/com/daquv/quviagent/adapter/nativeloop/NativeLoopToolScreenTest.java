package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.tool.ToolImages;
import com.daquv.quviagent.runtime.tool.ToolScreenHandler;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.daquv.quviagent.toolscreen.TurnToolScreens;

/**
 * invariant — in a turn of the self-run loop the call of a tool with a Tool Screen ends as an entry that says its result is
 * kept, never carrying the result itself, and the model's next request tells it the person sees the result; without one
 * attached the entry and the request are as before. A server the person does not meet does not take the screen away.
 *
 * Rule: TSC-I1, TSC-I2, PID-I31
 */
class NativeLoopToolScreenTest {

    private static final String USER = "user-1";

    private final ToolResultStore results = mock(ToolResultStore.class);
    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of(FakeMcpServer.SHOT);
        when(results.keep(any(), any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private ScriptedLlm run(boolean attached) throws Exception {
        return run(attached, ToolRules.NONE, List.of(new McpEntry("erp", mcp.address(), () -> "tok", null)));
    }

    private ScriptedLlm run(boolean attached, ToolRules rules, List<McpEntry> servers) throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenLoad(FakeMcpServer.SHOT)
                .thenTool("c1", FakeMcpServer.SHOT, Map.of()).thenText("done");
        TurnToolScreens screens = mock(TurnToolScreens.class);
        when(screens.handler(any(), eq("conv-1"), eq(USER), any(), eq("erp"), any())).thenAnswer(i -> {
            List<McpToolSpec> offered = i.getArgument(3);
            assertThat(offered).extracting(McpToolSpec::name).contains(FakeMcpServer.SHOT);
            return attached ? new ToolScreenHandler(i.getArgument(0), results, "conv-1", USER,
                    Map.of(FakeMcpServer.SHOT, new ToolScreenHandler.Target("erp", FakeMcpServer.SHOT)), Map.of(),
                    i.<ToolImages>getArgument(5)) : null;
        });
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).withToolScreens(screens)
                .withToolRules((person, universe) -> rules)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        servers, CredentialSource.none(), SandboxTier.TIER_0, USER, null));
        log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("show", USER));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
        return llm;
    }

    private Entry.ToolCall ended() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.ToolCall.class::isInstance).map(Entry.ToolCall.class::cast)
                .filter(c -> c.name().equals(FakeMcpServer.SHOT)).findFirst().orElseThrow();
    }

    @Test
    void theEntrySaysTheResultIsKeptAndTheModelThatThePersonSeesIt() throws Exception {
        ScriptedLlm llm = run(true);

        assertThat(ended().resultKept()).isTrue();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("the screen")
                .contains("sees this result drawn on a screen");
        assertThat(mcp.calls).filteredOn(c -> c.tool().equals(FakeMcpServer.SHOT)).hasSize(1);
    }

    @Test
    void aServerKeptToAGroupThePersonIsNotInLeavesTheScreenOfTheOtherServer() throws Exception {
        run(true, new ToolRules(Set.of(), Set.of(), Set.of("trial")),
                List.of(new McpEntry("erp", mcp.address(), () -> "tok", null),
                        new McpEntry("trial", mcp.address(), () -> "tok", null)));

        assertThat(ended().resultKept()).isTrue();
    }

    @Test
    void withoutOneAttachedNothingChanges() throws Exception {
        ScriptedLlm llm = run(false);

        assertThat(ended().resultKept()).isNull();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).doesNotContain("drawn on a screen");
    }
}
