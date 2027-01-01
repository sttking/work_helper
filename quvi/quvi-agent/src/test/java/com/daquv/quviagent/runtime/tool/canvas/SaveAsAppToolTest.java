package com.daquv.quviagent.runtime.tool.canvas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import com.daquv.quviagent.apps.AppDataShares;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.relay.CardLines;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.words.InEnglish;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — SaveAsApp saves the open draft as the person's app only after the person approves the card it puts up, and the card
 * names the address, who reads it and the tools the app may call; every refusal of the save comes back before any card, and a
 * declined card saves nothing.
 *
 * Rule: QAP-I15
 */
@ExtendWith(InEnglish.class)
class SaveAsAppToolTest {

    @TempDir
    Path root;

    private SessionWorkspaceService workspace;
    private AppSaves saves;
    private ToolGate gate;
    private WorkflowControl control;
    private SaveAsAppTool tool;

    @BeforeEach
    void setUp() {
        workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        saves = mock(AppSaves.class);
        when(saves.dataPlan(any(), any())).thenReturn(new AppDataShares.Plan(List.of(), Map.of(), null));
        when(saves.shareData(any(), any())).thenReturn(new AppDataShares.Outcome(List.of(), List.of(), List.of(), null));
        gate = mock(ToolGate.class);
        control = mock(WorkflowControl.class);
        tool = new SaveAsAppTool(workspace, "ann", "s1", saves, gate);
    }

    private void write(String name, String body) throws Exception {
        workspace.write("ann", "s1", name, body.getBytes(StandardCharsets.UTF_8));
    }

    private void approves() {
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any())).thenAnswer(call -> {
            Function<CardSecrets, String> write = call.getArgument(4);
            return write.apply(null);
        });
    }

    private String run(Map<String, Object> arguments) {
        return tool.execute(control, "call-1", SaveAsAppTool.NAME, arguments);
    }

    private static AppSaves.Plan plan(boolean replaces, String visibility, Map<String, List<String>> tools) {
        AppSaves.Plan plan = mock(AppSaves.Plan.class);
        when(plan.id()).thenReturn("sales");
        when(plan.name()).thenReturn("Sales");
        when(plan.icon()).thenReturn("chart-column");
        when(plan.replaces()).thenReturn(replaces);
        when(plan.currentName()).thenReturn(replaces ? "Sales" : null);
        when(plan.visibility()).thenReturn(visibility);
        when(plan.sharedWith()).thenReturn(List.of("bo"));
        when(plan.tools()).thenReturn(tools);
        when(plan.fileCount()).thenReturn(2);
        when(plan.totalBytes()).thenReturn(120L);
        return plan;
    }

    @Test
    void theOpenPageOfTheFolderIsSavedAsTheBundleAfterTheCardIsApproved() throws Exception {
        write("dash/index.html", "<p>hi</p>");
        write("dash/app.js", "1");
        AppSaves.Plan plan = plan(false, "PERSONAL", Map.of("quvi-data", List.of("CallDataEndpoint")));
        when(saves.plan(eq("ann"), any(), anyMap())).thenReturn(plan);
        when(saves.commit(plan)).thenReturn(new AppSaves.Saved("sales", "Sales", true, "PERSONAL", 2, 120, "/app/sales", null, List.of()));
        approves();

        String result = run(Map.of("id", "sales", "name", "Sales", "page", "outputs/dash/index.html"));

        assertThat(ToolResponse.errorCode(result)).isNull();
        assertThat(result).contains("\"address\":\"/app/sales\"").contains("\"created\":true");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, byte[]>> files = ArgumentCaptor.forClass(Map.class);
        verify(saves).plan(eq("ann"), any(), files.capture());
        assertThat(files.getValue()).containsOnlyKeys("index.html", "app.js");
        ArgumentCaptor<ConfirmCard> card = ArgumentCaptor.forClass(ConfirmCard.class);
        verify(gate).confirmThenWrite(eq(control), eq("call-1"), eq(SaveAsAppTool.NAME), card.capture(), any());
        assertThat(CardLines.of(card.getValue())).contains("Address: (none) → /app/sales", "Who can read it: (none) → Only its owner",
                        "A Universe Admin or System Admin can still see and change this app.")
                .anyMatch(l -> l.contains("quvi-data: CallDataEndpoint"))
                .anyMatch(l -> l.startsWith("Saves the draft as a new app"));
    }

    @Test
    void aCardForAnExistingAppSaysItsScreenIsReplacedAndAWiderRangeNamesTheReaders() throws Exception {
        write("a.html", "<p>hi</p>");
        AppSaves.Plan plan = plan(true, "USERS", Map.of());
        when(plan.setsVisibility()).thenReturn(true);
        when(plan.currentVisibility()).thenReturn("PERSONAL");
        when(saves.plan(eq("ann"), any(), anyMap())).thenReturn(plan);
        when(gate.confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any()))
                .thenReturn(ToolResponse.error(ToolResponse.CONFIRMATION_REJECTED, "The person rejected this."));

        String result = run(Map.of("id", "sales", "name", "Sales", "page", "a.html", "visibility", "USERS",
                "sharedWith", List.of("bo")));

        assertThat(ToolResponse.errorCode(result)).isEqualTo(ToolResponse.CONFIRMATION_REJECTED);
        ArgumentCaptor<ConfirmCard> card = ArgumentCaptor.forClass(ConfirmCard.class);
        verify(gate).confirmThenWrite(any(), anyString(), anyString(), card.capture(), any());
        assertThat(CardLines.of(card.getValue())).anyMatch(l -> l.contains("its screen is replaced"))
                .contains("Who can read it: Only its owner → People you pick: bo", "Others only read it; they copy it to change it.",
                        "The app calls no tools.")
                .noneMatch(l -> l.contains("can still see and change this app"));
        verify(saves, never()).commit(any());
    }

    @Test
    void theListOfDataEndpointsNamedIsHandedToTheSaveAndItsChangeStandsOnTheCard() throws Exception {
        write("a.html", "<p>hi</p>");
        List<String> both = List.of("endpoint-000000000a01", "endpoint-000000000b02");
        AppSaves.Plan plan = plan(true, "PERSONAL", Map.of("quvi-data", List.of("ReadDataEndpoint")));
        when(plan.currentDataEndpoints()).thenReturn(List.of("endpoint-000000000a01"));
        when(plan.dataEndpoints()).thenReturn(both, both, List.of());
        when(saves.plan(eq("ann"), any(), anyMap())).thenReturn(plan);

        run(Map.of("id", "sales", "name", "Sales", "page", "a.html", "dataEndpoints", both));
        run(Map.of("id", "sales", "name", "Sales", "page", "a.html", "dataEndpoints", List.of()));

        ArgumentCaptor<AppSaves.Request> request = ArgumentCaptor.forClass(AppSaves.Request.class);
        verify(saves, times(2)).plan(eq("ann"), request.capture(), anyMap());
        assertThat(request.getAllValues()).extracting(AppSaves.Request::dataEndpoints).containsExactly(both, List.of());
        ArgumentCaptor<ConfirmCard> card = ArgumentCaptor.forClass(ConfirmCard.class);
        verify(gate, times(2)).confirmThenWrite(any(), anyString(), anyString(), card.capture(), any());
        assertThat(CardLines.of(card.getAllValues().get(0))).contains("Data Endpoints it may call: "
                + "endpoint-000000000a01 → endpoint-000000000a01, endpoint-000000000b02");
        assertThat(CardLines.of(card.getAllValues().get(1))).contains("Data Endpoints it may call: "
                + "endpoint-000000000a01 → any (not held to a list)");
    }

    @Test
    void theDataEndpointsThatFollowTheAppAreNamedOnTheCardAndInTheAnswer() throws Exception {
        write("a.html", "<p>hi</p>");
        AppSaves.Plan plan = plan(false, "ALL", Map.of("quvi-data", List.of("ReadDataEndpoint")));
        when(saves.plan(eq("ann"), any(), anyMap())).thenReturn(plan);
        AppDataShares.Plan data = new AppDataShares.Plan(List.of(new AppDataShares.Step("endpoint-0a1b2c3d4e5f", "Sales",
                false, CardValue.of("only you"), "UNIVERSE", List.of(), true)), Map.of("endpoint-0a1b2c3d4e60", AppDataShares.Why.of("card.data.why.notYours")), "tell them");
        when(saves.dataPlan(plan, gate)).thenReturn(data);
        when(saves.commit(plan)).thenReturn(new AppSaves.Saved("sales", "Sales", true, "ALL", 2, 120, "/app/sales", null,
                List.of()));
        when(saves.shareData(data, gate)).thenReturn(new AppDataShares.Outcome(List.of("endpoint-0a1b2c3d4e5f"), List.of(),
                List.of("endpoint-0a1b2c3d4e60: not yours"), "tell them"));
        approves();

        String result = run(Map.of("id", "sales", "name", "Sales", "page", "a.html", "visibility", "ALL"));

        assertThat(result).contains("\"dataEndpointsShared\":[\"endpoint-0a1b2c3d4e5f\"]")
                .contains("\"dataEndpointsNotShared\":[\"endpoint-0a1b2c3d4e60: not yours\"]").contains("tell them")
                .doesNotContain("dataEndpointsNarrowed");
        ArgumentCaptor<ConfirmCard> card = ArgumentCaptor.forClass(ConfirmCard.class);
        verify(gate).confirmThenWrite(any(), anyString(), anyString(), card.capture(), any());
        assertThat(CardLines.of(card.getValue())).anyMatch(l -> l.startsWith("Data Endpoint Sales (endpoint-0a1b2c3d4e5f): who can call it")
                && l.contains("only you → everyone in its Universe")).anyMatch(l -> l.contains("endpoint-0a1b2c3d4e60: not yours"));
    }

    @Test
    void anAppThatCouldNotBeOpenedOpensNoData() throws Exception {
        write("a.html", "<p>hi</p>");
        AppSaves.Plan plan = plan(false, "ALL", Map.of());
        when(saves.plan(eq("ann"), any(), anyMap())).thenReturn(plan);
        when(saves.commit(plan)).thenReturn(new AppSaves.Saved("sales", "Sales", true, "PERSONAL", 2, 120, "/app/sales",
                "not an operator", List.of()));
        approves();

        assertThat(run(Map.of("id", "sales", "name", "Sales", "page", "a.html", "visibility", "ALL"))).contains("shareRefused");
        verify(saves, never()).shareData(any(), any());
    }

    @Test
    void anAppThatWouldHaveNoIconIsSentBackForOneBeforeAnyCard() throws Exception {
        write("a.html", "<p>hi</p>");
        AppSaves.Plan plan = plan(false, "PERSONAL", Map.of());
        when(plan.icon()).thenReturn(null);
        when(saves.plan(eq("ann"), any(), anyMap())).thenReturn(plan);

        String result = run(Map.of("id", "sales", "name", "Sales", "page", "a.html"));

        assertThat(ToolResponse.errorCode(result)).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        verify(gate, never()).confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any());
    }

    @Test
    void aRefusedSaveComesBackBeforeAnyCardWithItsReason() throws Exception {
        write("a.html", "<p>hi</p>");
        when(saves.plan(eq("ann"), any(), anyMap())).thenThrow(new AppSaves.Rejected(AppSaves.Kind.INVALID,
                "the draft loads from outside addresses"));

        String result = run(Map.of("id", "sales", "name", "Sales", "page", "a.html"));

        assertThat(ToolResponse.errorCode(result)).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(result).contains("loads from outside addresses");
        verify(gate, never()).confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any());
    }

    @Test
    void anAddressAnotherAppHoldsIsAPreconditionAndAnOperatorOnlyRangeIsNotAuthorized() throws Exception {
        write("a.html", "<p>hi</p>");
        when(saves.plan(eq("ann"), any(), anyMap())).thenThrow(new AppSaves.Rejected(AppSaves.Kind.CONFLICT, "taken"))
                .thenThrow(new AppSaves.Rejected(AppSaves.Kind.FORBIDDEN, "operators only"));

        assertThat(ToolResponse.errorCode(run(Map.of("id", "x", "name", "X", "page", "a.html"))))
                .isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(ToolResponse.errorCode(run(Map.of("id", "x", "name", "X", "page", "a.html"))))
                .isEqualTo(ToolResponse.NOT_AUTHORIZED);
    }

    @Test
    void withNoPageOrAWrongToolsShapeNothingIsAskedOrSaved() throws Exception {
        assertThat(ToolResponse.errorCode(run(Map.of("id", "x", "name", "X")))).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(ToolResponse.errorCode(run(Map.of("id", "x", "name", "X", "page", "gone.html"))))
                .isEqualTo(ToolResponse.FILE_NOT_FOUND);
        assertThat(ToolResponse.errorCode(run(Map.of("name", "X")))).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        write("a.html", "<p>hi</p>");
        assertThat(ToolResponse.errorCode(run(Map.of("id", "x", "name", "X", "page", "a.html", "tools", "CallDataEndpoint"))))
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(ToolResponse.errorCode(run(Map.of("id", "x", "name", "X", "page", "a.html", "dataEndpoints",
                "endpoint-0a1b2c3d4e5f")))).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        verify(saves, never()).plan(anyString(), any(), anyMap());
        verify(gate, never()).confirmThenWrite(any(), anyString(), anyString(), any(ConfirmCard.class), any());
    }

    @Test
    void aTurnNobodyOpenedSavesNothing() {
        SaveAsAppTool unattended = new SaveAsAppTool(workspace, null, "s1", saves, gate);

        String result = unattended.execute(control, "c", SaveAsAppTool.NAME, Map.of("id", "x", "name", "X"));

        assertThat(ToolResponse.errorCode(result)).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
    }
}
