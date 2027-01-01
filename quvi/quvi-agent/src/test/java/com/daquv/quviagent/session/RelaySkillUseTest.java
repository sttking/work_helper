package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpContext;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.SkillTool;

/**
 * invariant — a turn of an orchestrator with tools of its own that loads a Skill the person picked from the market is told to the
 * market as that person's use in that turn; a failed load, the person's own Skill, and a Skill that stands before a pick of the same
 * name are not.
 *
 * Rule: MKT-I8
 */
class RelaySkillUseTest {

    private final List<String> uses = new ArrayList<>();

    private final TurnCustomContext.Source source = new TurnCustomContext.Source() {
        @Override
        public TurnCustomContext forTurn(String initiator, Long universe) {
            return new TurnCustomContext(List.of(), List.of(), List.of(), List.of(), List.of(),
                    List.of(skill("minutes", "OWN-MINUTES")),
                    List.of(new TurnCustomContext.Item("weekly", "when asked", "PICKED-WEEKLY", 11L),
                            new TurnCustomContext.Item("Minutes", "when asked", "PICKED-MINUTES", 12L)));
        }

        @Override
        public void used(String initiator, String workflowId, List<Long> marketItemIds) {
            marketItemIds.forEach(id -> uses.add(initiator + " " + workflowId + " " + id));
        }
    };

    private static TurnCustomContext.Item skill(String name, String body) {
        return new TurnCustomContext.Item(name, "when asked", body);
    }

    @Test
    void onlyALoadedPickIsAUseOfThePersonInThatTurn() {
        ToolGate gate = mock(ToolGate.class);
        when(gate.readContext(any())).thenReturn(McpContext.NONE);
        WorkflowControl turn = new WorkflowControl("wf-1", event -> { });
        RelayTools.Services services = new RelayTools.Services(null, null, null, null, null, null, null, null, null,
                p -> false, (p, universe) -> false, 0, 0, 5, 0, null, null, source);
        OrchestratorInstructions instructions = new OrchestratorInstructions(source, Clock.systemUTC());
        RelayTools relay = new RelayTools(services, "bob", 1L, ZoneId.of("UTC"), gate, () -> turn, Workspace.none(), "c-1",
                name -> false, name -> false, null, products -> instructions.build("bob", 1L, ZoneId.of("UTC"), null, gate,
                        turn, Workspace.none(), "c-1", products), List::of, () -> { });

        assertThat(relay.specs()).as("standing in the list is not a use").isNotEmpty();
        assertThat(load(relay, "minutes")).contains("OWN-MINUTES");
        assertThat(load(relay, "nothing")).contains("INVALID_ARGUMENT");
        assertThat(uses).isEmpty();

        assertThat(load(relay, "weekly")).contains("PICKED-WEEKLY");
        assertThat(uses).containsExactly("bob wf-1 11");
    }

    private static String load(RelayTools relay, String name) {
        return relay.call("t-" + name, SkillTool.NAME, Map.of("skill", name));
    }
}
