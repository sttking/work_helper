package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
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
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchBackend;

/**
 * invariant — a built-in tool a Group makes ask first runs in the self-run loop only after the turn's person approves a card that
 * shows what is called, a subagent's call as much as the turn's own, and never when they reject it. The question stands on the
 * organization's limit and what follows on the person's decision; a built-in no Group names asks nothing.
 *
 * Purpose: invariant
 * Rule: BND-I1, BND-I5, PID-I31
 */
class GroupAsksBuiltInToolTest {

    private final List<AuditEntry> lines = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), lines::add);
    private final List<String> searched = new CopyOnWriteArrayList<>();
    private final List<Entry.Confirmation> cards = new CopyOnWriteArrayList<>();
    private OrchestratorSession session;

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    private void run(ScriptedLlm llm, Set<String> asks, Decision decision) throws Exception {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay, entry -> McpClient.none())
                .withWebSearch(WebSearch.of(query -> {
                    searched.add(query);
                    return new WebSearchBackend.Result("Sunny.", List.of(), false);
                }))
                .withToolRules((person, universe) -> new ToolRules(Set.of(), asks))
                .open(new OpenRequest("conv-asks", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(URI.create("http://mcp.example/mcp"), () -> "tok"), CredentialSource.none(),
                        SandboxTier.TIER_0, "ada"));
        EventLog log = new EventLog() {
            @Override
            public void onNext(OrchestratorEvent event) {
                super.onNext(event);
                if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation card) {
                    cards.add(card);
                    new Thread(() -> relay.decide(card.id(), decision, "ada")).start();
                }
            }
        };
        session.events().subscribe(log);
        session.say(new UserInput("what is the weather"));
        log.await(OrchestratorEvent.WorkflowCompleted.class::isInstance);
    }

    private static ScriptedLlm searching() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenLoad("SearchWeb")
                .thenTool("c1", "SearchWeb", Map.of("query", "weather in Seoul")).thenText("done");
    }

    private List<AuditEntry.Basis> basisOf(AuditEntry.Action action) {
        return lines.stream().filter(l -> l.action() == action).map(AuditEntry::basis).toList();
    }

    @Test
    void itRunsAfterTheApprovalAndTheLinesSayWhoAskedAndWhoDecided() throws Exception {
        run(searching(), Set.of("SearchWeb"), Decision.APPROVE);

        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.tool()).isEqualTo("SearchWeb");
            assertThat(card.toString()).contains("weather in Seoul");
        });
        assertThat(searched).containsExactly("weather in Seoul");
        assertThat(basisOf(AuditEntry.Action.CONFIRMATION_REQUESTED)).containsExactly(AuditEntry.Basis.LIMIT);
        assertThat(basisOf(AuditEntry.Action.TOOL_RESULT)).containsExactly(AuditEntry.Basis.PERSON);
    }

    @Test
    void aRejectedCallDoesNotRunAndTheModelIsTold() throws Exception {
        ScriptedLlm llm = searching();
        run(llm, Set.of("SearchWeb"), Decision.REJECT);

        assertThat(searched).isEmpty();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("CONFIRMATION_REJECTED");
    }

    @Test
    void aSubagentsCallIsAskedToo() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenTool("d1", "delegate", Map.of("task", "look it up", "tools", List.of("SearchWeb")))
                .thenTool("s1", "SearchWeb", Map.of("query", "weather in Seoul")).thenText("not allowed").thenText("done");
        run(llm, Set.of("SearchWeb"), Decision.REJECT);

        assertThat(cards).extracting(Entry.Confirmation::tool).containsExactly("SearchWeb");
        assertThat(searched).isEmpty();
    }

    @Test
    void aToolNoGroupNamesAsksNothing() throws Exception {
        run(searching(), Set.of("Bash"), Decision.REJECT);

        assertThat(cards).isEmpty();
        assertThat(searched).hasSize(1);
        assertThat(basisOf(AuditEntry.Action.TOOL_RESULT)).containsExactly(AuditEntry.Basis.RULE);
    }
}
