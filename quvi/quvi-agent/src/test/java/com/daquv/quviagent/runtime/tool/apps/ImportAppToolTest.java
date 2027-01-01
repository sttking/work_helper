package com.daquv.quviagent.runtime.tool.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.relay.CardLines;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.words.InEnglish;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — ImportApp makes a new app from a file in the conversation only after the person approves the one card it puts up,
 * and the card names the address, who reads it, the tools the app may call and every query that becomes a Data Endpoint,
 * saying which change data; a file it cannot read is refused before any card, and a declined card makes nothing. A file the
 * App list put in the conversation is read whole, though it is over what an attachment may be.
 *
 * Rule: QAP-C18
 */
@ExtendWith(InEnglish.class)
class ImportAppToolTest {

    @TempDir
    Path root;

    private SessionWorkspaceService workspace;
    private AppTransfers transfers;
    private ToolGate gate;
    private WorkflowControl control;
    private ImportAppTool tool;

    @BeforeEach
    void setUp() throws Exception {
        workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        transfers = mock(AppTransfers.class);
        when(transfers.maxFileBytes()).thenReturn(1024L * 1024);
        gate = mock(ToolGate.class);
        control = mock(WorkflowControl.class);
        tool = new ImportAppTool(workspace, "ann", "s1", transfers, gate);
        workspace.put("ann", "s1", "sales.quvi-app.json", "{}".getBytes(StandardCharsets.UTF_8));
    }

    private static AppTransfers.Plan plan() {
        AppTransfers.Plan plan = mock(AppTransfers.Plan.class);
        when(plan.fromReport()).thenReturn(false);
        when(plan.address()).thenReturn("sales-2");
        when(plan.name()).thenReturn("Sales");
        when(plan.fileCount()).thenReturn(3);
        when(plan.tools()).thenReturn(Map.of("quvi-data", List.of("CallDataEndpoint")));
        when(plan.endpoints()).thenReturn(List.of(new AppTransfers.Endpoint("endpoint-000000000001", "Sales by month",
                "SELECT month, SUM(amount) FROM sales GROUP BY month", false), new AppTransfers.Endpoint("endpoint-000000000002", "Close the month",
                "UPDATE months SET closed = 1", true)));
        when(plan.leftOut()).thenReturn(List.of());
        return plan;
    }

    @Test
    void theCardNamesWhatIsMadeAndTheImportRunsOnlyOnApproval() {
        AppTransfers.Plan plan = plan();
        when(transfers.planImport(eq("ann"), any())).thenReturn(plan);
        when(transfers.commitImport(eq("ann"), eq(plan), any())).thenReturn(new AppTransfers.Imported("sales-2", "Sales",
                "/app/sales-2", List.of(new AppTransfers.Made("endpoint-000000000001", "endpoint-0000000000a1", false,
                        true), new AppTransfers.Made("endpoint-000000000002", "endpoint-0000000000a2", true, true)),
                List.of()));
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any())).thenAnswer(call -> {
            Function<CardSecrets, String> write = call.getArgument(4);
            return write.apply(null);
        });

        String result = tool.execute(control, "c1", ImportAppTool.NAME, Map.of("file", "sales.quvi-app.json"));

        ArgumentCaptor<ConfirmCard> card = ArgumentCaptor.forClass(ConfirmCard.class);
        verify(gate).confirmThenWrite(eq(control), eq("c1"), eq(ImportAppTool.NAME), card.capture(), any());
        assertThat(CardLines.of(card.getValue()))
                .startsWith("Imports the app in \"sales.quvi-app.json\" as a new app of yours.")
                .contains("Address: (none) → /app/sales-2", "Name: (none) → Sales", "Files: (none) → 3",
                        "Who can read it: (none) → Only its owner",
                        "New Data Endpoint: Sales by month: (none) → SELECT month, SUM(amount) FROM sales GROUP BY month",
                        "New Data Endpoint that changes data: Close the month: (none) → UPDATE months SET closed = 1")
                .anySatisfy(l -> assertThat(l).contains("quvi-data: CallDataEndpoint"))
                .anySatisfy(l -> assertThat(l).startsWith("Makes 2 of your own Data Endpoints"))
                .anySatisfy(l -> assertThat(l).startsWith("1 of them change data"));
        assertThat(ToolResponse.isError(result)).isFalse();
        assertThat(result).contains("\"address\":\"/app/sales-2\"", "\"visibility\":\"PERSONAL\"",
                "\"endpointId\":\"endpoint-0000000000a2\",\"write\":\"ACTIVE\"");
    }

    @Test
    void aDeclinedCardMakesNothing_andItShowedEveryDataEndpointWithItsWholeSql() {
        AppTransfers.Plan plan = plan();
        String sql = "SELECT " + "a, ".repeat(400) + "b FROM t WHERE k = ";
        when(plan.endpoints()).thenReturn(IntStream.range(0, 40)
                .mapToObj(i -> new AppTransfers.Endpoint("endpoint-" + i, "Question " + i, sql + i, false)).toList());
        when(transfers.planImport(eq("ann"), any())).thenReturn(plan);
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any()))
                .thenReturn(ToolResponse.error(ToolResponse.CONFIRMATION_REJECTED, "rejected"));

        String result = tool.execute(control, "c1", ImportAppTool.NAME, Map.of("file", "sales.quvi-app.json"));

        assertThat(ToolResponse.codeOf(result)).isEqualTo(ToolResponse.CONFIRMATION_REJECTED);
        verify(transfers, never()).commitImport(any(), any(), any());
        ArgumentCaptor<ConfirmCard> card = ArgumentCaptor.forClass(ConfirmCard.class);
        verify(gate).confirmThenWrite(any(), anyString(), anyString(), card.capture(), any());
        assertThat(card.getValue().changes()).filteredOn(c -> c.target().startsWith("Question ")).hasSize(40)
                .anySatisfy(c -> assertThat(c.shown().to()).isEqualTo(sql + 39));
    }

    @Test
    void aFileNotInTheConversationOrNotAnAppIsRefusedBeforeAnyCard() {
        when(transfers.planImport(eq("ann"), any()))
                .thenThrow(new AppTransfers.Rejected(AppTransfers.Kind.INVALID, "the file is not JSON"));

        String missing = tool.execute(control, "c1", ImportAppTool.NAME, Map.of("file", "nowhere.json"));
        String unreadable = tool.execute(control, "c2", ImportAppTool.NAME, Map.of("file", "sales.quvi-app.json"));

        assertThat(ToolResponse.codeOf(missing)).isEqualTo(ToolResponse.FILE_NOT_FOUND);
        assertThat(ToolResponse.codeOf(unreadable)).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        verify(gate, never()).confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any());
    }

    @Test
    void aFileOverTheAttachmentLimitFromTheAppListIsReadWhole() throws Exception {
        byte[] big = new byte[600 * 1024];
        java.util.Arrays.fill(big, (byte) ' ');
        workspace.write("ann", "s1", "report.json", big);
        AppTransfers.Plan plan = plan();
        when(transfers.planImport(eq("ann"), any())).thenReturn(plan);
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any()))
                .thenReturn(ToolResponse.error(ToolResponse.CONFIRMATION_REJECTED, "rejected"));

        tool.execute(control, "c1", ImportAppTool.NAME, Map.of("file", "outputs/report.json"));

        ArgumentCaptor<byte[]> read = ArgumentCaptor.forClass(byte[].class);
        verify(transfers).planImport(eq("ann"), read.capture());
        assertThat(read.getValue()).hasSize(big.length);
    }
}
