package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.settings.OrchestratorAdapterOperations;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService.Request;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService.View;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * invariant — the model, the effort and the timeouts of Claude Code and Codex change only on a card a System Admin presses, the card
 * lists only what changes from the value now in force (a product default shown as such), a cell left out of the request keeps what is
 * saved, and each save or restore leaves an Audit Log line.
 *
 * Rule: AGH-I38, AGH-I35
 */
class OrchestratorAdaptersAreaTest {

    private OrchestratorAdapterSettingsService service;
    private AuditLog audit;
    private SystemAdmins admins;
    private Relay relay;
    private WorkflowControl control;
    private EditAreasTool tool;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    private static View view(String adapter, Request values) {
        return new View(adapter, "saved", values, new OrchestratorAdapterSettingsService.Defaults(null, null, 30, 60),
                "root", null);
    }

    @BeforeEach
    void setUp() {
        service = mock(OrchestratorAdapterSettingsService.class);
        audit = mock(AuditLog.class);
        admins = mock(SystemAdmins.class);
        when(admins.holds("root")).thenReturn(true);
        when(admins.holds("root", SettingPermissions.ORCHESTRATOR_ADAPTER_CONFIGURE)).thenReturn(true);
        when(service.view("claude")).thenReturn(view("claude", new Request("sonnet", "low", null, null)));
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        control = new WorkflowControl("workflow-1", events::add);
        tool = new EditAreasTool(SettingBundle.SETTINGS,
                new SettingAreas(List.of(new OrchestratorAdaptersArea(admins, new OrchestratorAdapterOperations(service, audit)))), "root",
                relay.gate("root", "conv-1", McpClient.none()));
    }

    private static Map<String, Object> set(String id, Map<String, Object> values) {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "orchestrator-adapters");
        args.put("op", "set");
        args.put("id", id);
        args.put("values", values);
        return args;
    }

    private CompletableFuture<String> start(Map<String, Object> arguments) {
        return CompletableFuture.supplyAsync(() -> tool.execute(control, "call-1", "EditSettings", arguments));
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
    void anApprovedCardListsOnlyWhatChangesKeepsTheCellsLeftOutAndLeavesAnAuditLine() throws Exception {
        when(service.save(eq("root"), eq("claude"), any())).thenReturn(
                view("claude", new Request("sonnet", "high", null, 120)));

        CompletableFuture<String> running = start(set("claude", Map.of("effort", "high", "openTimeoutSeconds", 120)));
        Entry.Confirmation card = awaitCard();
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target)
                .containsExactlyInAnyOrder("effort", "openTimeoutSeconds");
        assertThat(card.changes()).filteredOn(c -> c.target().equals("openTimeoutSeconds"))
                .extracting(Entry.Confirmation.Change::from).containsExactly("60 (default)");
        verify(service, never()).save(any(), any(), any());

        relay.decide(card.id(), Decision.APPROVE, "root");
        assertThat(ToolResponse.errorCode(running.get(10, TimeUnit.SECONDS))).isNull();

        ArgumentCaptor<Request> saved = ArgumentCaptor.forClass(Request.class);
        verify(service).save(eq("root"), eq("claude"), saved.capture());
        assertThat(saved.getValue()).isEqualTo(new Request("sonnet", "high", null, 120));
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(AuditEntry.Action.SETTING_CHANGED);
        assertThat(entry.getValue().tool()).isEqualTo("setting:orchestrator-adapters:claude");
    }

    @Test
    void aDeclinedCardSavesNothing() throws Exception {
        CompletableFuture<String> running = start(set("claude", Map.of("model", "opus")));
        relay.decide(awaitCard().id(), Decision.REJECT, "root");

        assertThat(ToolResponse.errorCode(running.get(10, TimeUnit.SECONDS)))
                .isEqualTo(ToolResponse.CONFIRMATION_REJECTED);
        verify(service, never()).save(any(), any(), any());
        verify(audit, never()).record(any());
    }

    @Test
    void anAdapterThatIsNeitherClaudeNorCodexIsRefusedBeforeAnyCard() {
        String result = tool.execute(control, "call-1", "EditSettings", set("gemini", Map.of("model", "x")));

        assertThat(ToolResponse.errorCode(result)).isNotNull();
        assertThat(events).isEmpty();
        verify(service, never()).save(any(), any(), any());
    }

    @Test
    void aPersonWhoIsNotASystemAdminIsNotOfferedTheArea() {
        SettingAreas areas = new SettingAreas(List.of(new OrchestratorAdaptersArea(admins, new OrchestratorAdapterOperations(service, audit))));

        assertThat(areas.offers(SettingBundle.SETTINGS, "ann")).isFalse();
        assertThat(areas.offers(SettingBundle.SETTINGS, "root")).isTrue();
    }
}
