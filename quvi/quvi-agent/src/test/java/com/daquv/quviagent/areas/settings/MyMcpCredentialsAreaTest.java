package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * boundary — a person's own key for a personal-key MCP Server is saved by conversation only from the card's secret input:
 * a key passed as an argument is refused, nothing is written before the person presses, and the key is in no result.
 * A server the person signs in to is read as connected or not, connected again by a link that needs no card and drops
 * nothing, and disconnected only on the press; a server kept from the person is not there.
 *
 * Rule: AGH-I35 · PID-I37
 */
class MyMcpCredentialsAreaTest {

    private static final String KEY = "sk-person-own-0123456789abcdef";

    private static final URI OTHER = URI.create("https://other.example.com/mcp");

    private McpServers servers;
    private Accounts accounts;
    private McpOAuthService grants;
    private Memberships memberships;
    private Relay relay;
    private WorkflowControl control;
    private EditAreasTool tool;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        servers = mock(McpServers.class);
        accounts = mock(Accounts.class);
        when(accounts.usable("ann")).thenReturn(Optional.of(mock(Account.class)));
        when(servers.attachable()).thenReturn(List.of(new McpServer("erp", URI.create("https://erp.example.com/mcp"), true,
                false, McpAuthMode.PERSONAL_KEY, "Authorization", "Bearer ", false, null),
                new McpServer("other", OTHER, true, false),
                new McpServer("trusts-quring", URI.create("https://in.example.com/mcp"), false, true)));
        grants = mock(McpOAuthService.class);
        memberships = mock(Memberships.class);
        when(memberships.restrictions("ann", null)).thenReturn(Memberships.Restrictions.NONE);
        when(servers.listMyCredentials("ann")).thenReturn(List.of());
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        control = new WorkflowControl("workflow-1", events::add);
        tool = new EditAreasTool(SettingBundle.SETTINGS,
                new SettingAreas(List.of(new MyMcpCredentialsArea(accounts, servers, grants,
                        memberships, (session, person) -> null))), "ann",
                relay.gate("ann", "conv-1", McpClient.none()));
    }

    private static Map<String, Object> set(Object key) {
        return Map.of("area", "my-mcp-credentials", "op", "set", "id", "erp", "values", Map.of("key", key));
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
    void theKeyIsTakenFromTheCardAndSavedOnlyOnThePress() throws Exception {
        CompletableFuture<String> running = CompletableFuture.supplyAsync(
                () -> tool.execute(control, "call-1", "EditSettings", set(Map.of("secret", true))));
        Entry.Confirmation card = awaitCard();
        verify(servers, never()).saveMyCredential(anyString(), anyString(), anyString());

        relay.decide(card.id(), Decision.APPROVE, "ann", new CardSecrets(Map.of("key", KEY)));
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(ToolResponse.errorCode(result)).isNull();
        assertThat(result).doesNotContain(KEY);
        verify(servers).saveMyCredential("ann", "erp", KEY);
    }

    @Test
    void aKeyPassedAsAnArgumentIsRefusedAndNoCardIsPutUp() {
        String result = tool.execute(control, "call-1", "EditSettings", set(KEY));

        assertThat(ToolResponse.errorCode(result)).isNotNull();
        assertThat(events).isEmpty();
        verify(servers, never()).saveMyCredential(anyString(), anyString(), anyString());
    }

    private static Map<String, Object> edit(String op, String id) {
        return Map.of("area", "my-mcp-credentials", "op", op, "id", id);
    }

    @Test
    void eachServerSaysWhetherItIsConnectedAndAsWhom() {
        MyMcpCredentialsArea area = area();
        when(grants.connection("ann", OTHER)).thenReturn(Optional.empty());
        assertThat(area.read("ann")).isEqualTo(List.of(Map.of("server", "erp", "keyStored", false),
                Map.of("server", "other", "connected", false)));

        when(grants.connection("ann", OTHER)).thenReturn(Optional.of(new McpOAuthService.Connection("ann-there")));
        assertThat(area.read("ann")).isEqualTo(List.of(Map.of("server", "erp", "keyStored", false),
                Map.of("server", "other", "connected", true, "account", "ann-there")));
    }

    @Test
    void connectingAgainGivesALinkWithNoCardAndDropsNothing() {
        when(grants.reconnect("ann", OTHER)).thenReturn("https://quring.example/api/mcp-oauth/authorize?ticket=t");

        String result = tool.execute(control, "call-1", "EditSettings", edit("test", "other"));

        assertThat(result).contains("https://quring.example/api/mcp-oauth/authorize?ticket=t");
        assertThat(events).isEmpty();
        verify(grants, never()).disconnect(anyString(), any());
        assertThat(ToolResponse.errorCode(tool.execute(control, "call-2", "EditSettings", edit("test", "erp")))).isNotNull();
        assertThat(ToolResponse.errorCode(tool.execute(control, "call-3", "EditSettings", edit("test", "trusts-quring"))))
                .isNotNull();
    }

    @Test
    void aConnectionIsDroppedOnlyOnThePress() throws Exception {
        when(grants.connection("ann", OTHER)).thenReturn(Optional.of(new McpOAuthService.Connection("ann-there")));
        when(grants.disconnect("ann", OTHER)).thenReturn(true);
        CompletableFuture<String> running = CompletableFuture.supplyAsync(
                () -> tool.execute(control, "call-1", "EditSettings", edit("delete", "other")));
        Entry.Confirmation card = awaitCard();
        verify(grants, never()).disconnect(anyString(), any());

        relay.decide(card.id(), Decision.APPROVE, "ann", CardSecrets.NONE);

        assertThat(ToolResponse.errorCode(running.get(10, TimeUnit.SECONDS))).isNull();
        verify(grants).disconnect("ann", OTHER);
        verify(servers, never()).deleteMyCredential(anyString(), anyString());
    }

    @Test
    void aServerKeptFromThePersonIsNotThere() {
        when(memberships.restrictions("ann", null)).thenReturn(new Memberships.Restrictions(Set.of(), Optional.empty(),
                Set.of(), Set.of("other")));

        assertThat(area().read("ann")).isEqualTo(List.of(Map.of("server", "erp", "keyStored", false)));
        assertThat(ToolResponse.errorCode(tool.execute(control, "call-1", "EditSettings", edit("test", "other")))).isNotNull();
        verify(grants, never()).reconnect(anyString(), any());
    }

    private MyMcpCredentialsArea area() {
        return new MyMcpCredentialsArea(accounts, servers, grants, memberships, (session, person) -> null);
    }
}
