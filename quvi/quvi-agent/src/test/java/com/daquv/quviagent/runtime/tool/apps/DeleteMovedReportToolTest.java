package com.daquv.quviagent.runtime.tool.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * invariant — deleting a moved report's original always asks the data surface to keep the Data Endpoints the report embeds,
 * which its app still calls, whatever the model passed; it is refused, with nothing sent, until the move allows it.
 *
 * Rule: QAP-C15
 */
class DeleteMovedReportToolTest {

    private final ReportMoves moves = mock(ReportMoves.class);
    private final ToolGate gate = mock(ToolGate.class);
    private final WorkflowControl control = mock(WorkflowControl.class);
    private final DeleteMovedReportTool tool = new DeleteMovedReportTool("ann", moves, gate);

    @Test
    void theDeleteKeepsTheEndpointsTheAppStillCalls() {
        when(moves.cleanUpRefusal("ann", 7)).thenReturn(null);
        when(gate.call(any(), anyString(), anyString(), anyMap())).thenReturn(ToolResponse.success(Map.of("deleted", 7)));

        String result = tool.execute(control, "c1", DeleteMovedReportTool.NAME,
                Map.of("reportId", 7, "keepDataEndpoints", false));

        verify(gate).call(eq(control), eq("c1"), eq("DeleteMyReport"), eq(Map.of("id", 7L, "keepDataEndpoints", true)));
        assertThat(ToolResponse.isError(result)).isFalse();
    }

    @Test
    void untilTheMoveAllowsItNothingIsSent() {
        when(moves.cleanUpRefusal("ann", 7)).thenReturn("open its app /app/report-7 first");

        String result = tool.execute(control, "c1", DeleteMovedReportTool.NAME, Map.of("reportId", 7));

        assertThat(ToolResponse.codeOf(result)).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(ToolResponse.errorMessage(result)).contains("open its app /app/report-7 first");
        verify(gate, never()).call(any(), anyString(), anyString(), anyMap());
    }
}
