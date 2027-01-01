package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.contract.McpServersApi.ProbeStep;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.remotedir.SealedAccounts;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.toolscreen.ToolScreens;
import com.daquv.quviagent.words.InEnglish;

/**
 * boundary — registering an MCP Server by conversation reads the address the way the Settings screen does, returns a step
 * that stopped with what to do and registers nothing, and registers only when the person presses the card; the person's
 * name and answer about asking win over the server's suggestion, and a server with no name asks for one before any card.
 * An address is read and registered with the way of the conversation it is asked in, and a card for a server only a PC can
 * reach says so. After registering, the answer has the agent ask once about screens for the tools that only read and have
 * none, and make none by itself; for a server whose tools cannot be read yet it asks later, and with no such tool not at all.
 * A secret of a client registered in advance that a server's command printed encrypted is registered with nothing typed: the card
 * says where it was read and shows no secret, and a text made for another address or client opens nothing.
 *
 * Rule: AGH-I35, PID-I36, SEC-I8, TSC-I9
 */
@ExtendWith(InEnglish.class)
class McpServersAreaTest {

    private static final String ADDRESS = "https://erp.example.com/mcp";

    private McpServers servers;
    private final ToolScreens screens = mock(ToolScreens.class);
    private final SealedAccounts sealed = mock(SealedAccounts.class);
    private PcRoute.Source pcRoutes;
    private PcRoute route;
    private Relay relay;
    private WorkflowControl control;
    private EditAreasTool tool;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        servers = mock(McpServers.class);
        route = mock(PcRoute.class);
        pcRoutes = mock(PcRoute.Source.class);
        when(pcRoutes.of("conv-1", "ann")).thenReturn(route);
        when(servers.mayRegister("ann")).thenReturn(true);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        control = new WorkflowControl("workflow-1", events::add);
        tool = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(List.of(new McpServersArea(servers, pcRoutes, screens, sealed))),
                "ann",
                relay.gate("ann", "conv-1", McpClient.none()));
    }

    private McpServersApi.McpServerProbe probe(boolean registrable, String suggested, List<ProbeStep> steps) {
        return new McpServersApi.McpServerProbe(ADDRESS, registrable, steps, suggested, "Acme ERP", true,
                List.of("erp.orders.read"));
    }

    private static List<ProbeStep> passing() {
        return List.of(new ProbeStep("address", "ok", "ok", null), new ProbeStep("reach", "ok", "ok", null),
                new ProbeStep("metadata", "ok", "ok", null), new ProbeStep("resource", "ok", "ok", null),
                new ProbeStep("authorization", "warning", "noRegistration", "https://idp.example"));
    }

    private static Map<String, Object> add(Object... extra) {
        Map<String, Object> values = new HashMap<>();
        values.put("address", ADDRESS);
        for (int i = 0; i < extra.length; i += 2) {
            values.put((String) extra[i], extra[i + 1]);
        }
        return Map.of("area", "mcp-servers", "op", "add", "values", values);
    }

    private CompletableFuture<String> start(Map<String, Object> arguments) {
        return InEnglish.async(() -> tool.execute(control, "call-1", "EditSettings", arguments));
    }

    private Entry.Confirmation awaitCard() throws Exception {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no confirmation card was put up");
    }

    @Test
    void aStoppedStepComesBackWithWhatToDoAndNoCardIsPutUp() {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(probe(false, null, List.of(
                new ProbeStep("address", "ok", "ok", null), new ProbeStep("reach", "failed", "unreached", "refused"),
                new ProbeStep("metadata", "skipped", "skipped", null))));

        String result = tool.execute(control, "call-1", "EditSettings", add());

        assertThat(ToolResponse.errorCode(result)).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(result).contains("reach: failed (unreached, refused)").contains("check the address, the port")
                .contains("metadata: skipped");
        assertThat(events).isEmpty();
        verify(servers, never()).registerFrom(any(), anyString(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void anApprovedCardRegistersUnderTheSuggestedNameAndShowsWhatItWillHold() throws Exception {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(probe(true, "acme-erp", passing()));
        when(servers.registerFrom(route, "ann", "acme-erp", ADDRESS, false)).thenReturn(new McpServersApi.McpServer("acme-erp",
                ADDRESS, false, true, "ann", "2026-12-18T00:00:00Z"));

        CompletableFuture<String> running = start(add());
        Entry.Confirmation card = awaitCard();
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).contains("name", "address",
                "serverName", "calledWith", "asksBeforeWrites");
        assertThat(card.changes()).anyMatch(c -> c.to().contains("erp.orders.read"));
        assertThat(card.warning()).contains("accepts neither client registration");
        verify(servers, never()).registerFrom(any(), anyString(), anyString(), anyString(), anyBoolean());

        relay.decide(card.id(), Decision.APPROVE, "ann");
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(ToolResponse.errorCode(result)).isNull();
        verify(servers).registerFrom(route, "ann", "acme-erp", ADDRESS, false);
    }

    private String registered(List<ToolScreens.Candidate> tools) throws Exception {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(probe(true, "acme-erp", passing()));
        when(servers.registerFrom(route, "ann", "acme-erp", ADDRESS, false)).thenReturn(new McpServersApi.McpServer("acme-erp",
                ADDRESS, false, true, "ann", "2026-12-18T00:00:00Z"));
        when(screens.candidates("ann", "acme-erp", route)).thenReturn(tools);
        events.clear();
        CompletableFuture<String> running = start(add());
        relay.decide(awaitCard().id(), Decision.APPROVE, "ann");
        return running.get(10, TimeUnit.SECONDS);
    }

    @Test
    void afterRegisteringItAsksOnceAboutScreensForTheToolsThatHaveNone() throws Exception {
        assertThat(registered(List.of(new ToolScreens.Candidate("ListOrders", "Orders of a region"))))
                .contains("ListOrders", "up to three", "AskUserQuestion", "Only ask");
        assertThat(registered(null)).contains("cannot be read yet", "AskUserQuestion");
        assertThat(registered(List.of())).doesNotContain("AskUserQuestion");
    }

    @Test
    void thePersonsNameAndAnswerAboutAskingWinOverTheSuggestion() throws Exception {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(probe(true, "acme-erp", passing()));
        when(servers.registerFrom(route, "ann", "erp", ADDRESS, true)).thenReturn(new McpServersApi.McpServer("erp", ADDRESS, true,
                true, "ann", "2026-12-18T00:00:00Z"));

        CompletableFuture<String> running = start(add("name", "erp", "asksBeforeWrites", true));
        relay.decide(awaitCard().id(), Decision.APPROVE, "ann");
        running.get(10, TimeUnit.SECONDS);

        verify(servers).registerFrom(route, "ann", "erp", ADDRESS, true);
    }

    @Test
    void theCardForAServerOnlyAPcReachesSaysSo() throws Exception {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(new McpServersApi.McpServerProbe(ADDRESS, true, passing(),
                "acme-erp", "Acme ERP", false, List.of(), true));

        CompletableFuture<String> running = start(add());
        Entry.Confirmation card = awaitCard();
        relay.decide(card.id(), Decision.REJECT, "ann");
        running.get(10, TimeUnit.SECONDS);

        assertThat(card.changes()).filteredOn(c -> "reached".equals(c.target())).singleElement()
                .satisfies(c -> assertThat(c.to()).contains("only through a person's PC", "Apps"));
    }

    @Test
    void aDeclinedCardRegistersNothing() throws Exception {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(probe(true, "acme-erp", passing()));

        CompletableFuture<String> running = start(add());
        relay.decide(awaitCard().id(), Decision.REJECT, "ann");

        assertThat(ToolResponse.errorCode(running.get(10, TimeUnit.SECONDS)))
                .isEqualTo(ToolResponse.CONFIRMATION_REJECTED);
        verify(servers, never()).registerFrom(any(), anyString(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void withNoNameFromTheServerOrThePersonItAsksForOneBeforeAnyCard() {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(probe(true, null, passing()));

        String result = tool.execute(control, "call-1", "EditSettings", add());

        assertThat(ToolResponse.errorCode(result)).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(events).isEmpty();
    }

    @Test
    void aPersonWithoutThePermissionIsNotOfferedTheArea() {
        when(servers.mayRegister("bob")).thenReturn(false);
        SettingAreas areas = new SettingAreas(List.of(new McpServersArea(servers, pcRoutes, screens, sealed)));

        assertThat(areas.offers(SettingBundle.SETTINGS, "bob")).isFalse();
        assertThat(areas.offers(SettingBundle.SETTINGS, "ann")).isTrue();
    }

    private void outsideServer(String address, String clientId) {
        when(servers.probeFrom(route, "ann", ADDRESS)).thenReturn(new McpServersApi.McpServerProbe(ADDRESS, true, passing(), "acme-erp",
                "Acme ERP", false, List.of()));
        when(sealed.openClient("conv-1", "ann", "id-1")).thenReturn(Optional.of(new SealedAccounts.OpenedClient("c-1", "box-1",
                "print-secret", address, clientId, "zz-fake-secret")));
    }

    @Test
    void aSecretACommandPrintedEncryptedIsRegisteredWithNothingTyped() throws Exception {
        outsideServer(ADDRESS, "client-1");

        CompletableFuture<String> running = start(add("clientId", "client-1", "sealed", "id-1"));
        Entry.Confirmation card = awaitCard();
        relay.decide(card.id(), Decision.APPROVE, "ann");
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(card.changes()).anyMatch(c -> "clientSecret".equals(c.target()) && c.to().contains("box-1"));
        assertThat(card.toString()).contains("print-secret").doesNotContain("zz-fake-secret");
        assertThat(result).doesNotContain("zz-fake-secret");
        verify(servers).registerFrom(route, "ann", new McpServersApi.McpServerInput("acme-erp", ADDRESS, false, "OAUTH", null, null,
                "zz-fake-secret", "client-1", null, null), "box-1", "c-1");
    }

    @Test
    void aSecretMadeForAnotherAddressOrClientOrUnknownOrBesideATypedOneRegistersNothing() {
        outsideServer("https://elsewhere.example.com/mcp", "client-1");
        String otherAddress = tool.execute(control, "call-1", "EditSettings", add("clientId", "client-1", "sealed", "id-1"));
        outsideServer(ADDRESS, "client-2");
        String otherClient = tool.execute(control, "call-1", "EditSettings", add("clientId", "client-1", "sealed", "id-1"));
        String unknown = tool.execute(control, "call-1", "EditSettings", add("clientId", "client-1", "sealed", "id-2"));
        String both = tool.execute(control, "call-1", "EditSettings", add("clientId", "client-2", "sealed", "id-1",
                "clientSecret", Map.of("secret", true)));
        String noClient = tool.execute(control, "call-1", "EditSettings", add("sealed", "id-1"));

        assertThat(List.of(otherAddress, otherClient, unknown, both, noClient))
                .allSatisfy(r -> assertThat(ToolResponse.errorCode(r)).isNotNull()).noneMatch(r -> r.contains("zz-fake-secret"));
        assertThat(events).isEmpty();
        verify(servers, never()).registerFrom(any(), anyString(), any(), any(), any());
    }

    // The secret goes to the address registered here, and a text for the field alone names none.
    @Test
    void aTextThatNamesOnlyTheFieldIsNotTakenForTheClientsSecret() {
        outsideServer(ADDRESS, "client-1");
        when(sealed.openValue("conv-1", "ann", "0".repeat(20), "mcp-servers", "clientSecret")).thenReturn(Optional.of(
                new SealedAccounts.OpenedValue("c-1", "box-1", "print-secret", "zz-fake-secret")));
        EditAreasTool sealing = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(List.of(
                new McpServersArea(servers, pcRoutes, screens, sealed)), sealed), "ann", relay.gate("ann", "conv-1", McpClient.none()));

        String refused = sealing.execute(control, "call-1", "EditSettings", add("clientId", "client-1", "clientSecret",
                Map.of("sealed", "0".repeat(20))));

        assertThat(ToolResponse.errorCode(refused)).isNotNull();
        assertThat(refused).contains("names the address").doesNotContain("zz-fake-secret");
        assertThat(events).isEmpty();
    }
}
