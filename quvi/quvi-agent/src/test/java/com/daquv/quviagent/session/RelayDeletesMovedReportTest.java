package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.apps.DeleteMovedReportTool;

/**
 * invariant — an orchestrator with tools of its own is offered the tool that deletes a moved report's original under the same
 * conditions as the self-run loop: a person opened the turn, the data surface lists that person's reports, and no Group turned
 * the tool off.
 *
 * Rule: AGH-I31
 */
class RelayDeletesMovedReportTest {

    private static final Predicate<String> NONE_OFF = name -> false;

    private final ToolGate gate = mock(ToolGate.class);
    private final WorkflowControl control = mock(WorkflowControl.class);

    private RelayTools relay(String person, String served, Predicate<String> off) {
        when(gate.listTools()).thenReturn(List.of(new McpToolSpec(served, "", Map.of())));
        RelayTools.Services services = new RelayTools.Services(null, null, null, null, null, null, mock(ReportMoves.class),
                null, null, p -> false, (p, universe) -> false, 0, 0, 5, 0, null, null,
                TurnCustomContext.Source.NONE);
        return new RelayTools(services, person, 1L, ZoneId.of("UTC"), gate, () -> control, Workspace.none(), "conv-1",
                off, name -> false, null, products -> OrchestratorInstructions.Built.EMPTY, List::of, () -> { });
    }

    private static List<String> names(RelayTools relay) {
        return relay.specs().stream().map(McpToolSpec::name).toList();
    }

    @Test
    void aPersonsTurnWhoseDataSurfaceListsReportsOffersItAndTheCallReachesTheDataSurface() {
        RelayTools relay = relay("ann", ReportMoves.LIST, NONE_OFF);
        when(gate.call(any(), eq("c1"), eq("DeleteMyReport"), eq(Map.of("id", 7L, "keepDataEndpoints", true))))
                .thenReturn("deleted");

        assertThat(names(relay)).contains(DeleteMovedReportTool.NAME);
        assertThat(relay.call("c1", DeleteMovedReportTool.NAME, Map.of("reportId", 7))).isEqualTo("deleted");
    }

    @Test
    void withoutThePersonOrTheReportListOrWhenTurnedOffItIsNotOffered() {
        assertThat(names(relay(null, ReportMoves.LIST, NONE_OFF))).doesNotContain(DeleteMovedReportTool.NAME);
        assertThat(names(relay("ann", "lookup", NONE_OFF))).doesNotContain(DeleteMovedReportTool.NAME);
        assertThat(names(relay("ann", ReportMoves.LIST, DeleteMovedReportTool.NAME::equals)))
                .doesNotContain(DeleteMovedReportTool.NAME);
    }
}
