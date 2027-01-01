package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.mcp.McpConnectivityTester;
import com.daquv.quvi.service.mcp.McpServerJson;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.Catalog;
import com.daquv.quvi.service.mcp.McpServerVersionService.Kind;
import com.daquv.quvi.service.mcp.McpServerVersionService.Request;
import com.daquv.quvi.service.mcp.McpServerVersionService.ServerView;
import com.daquv.quvi.service.mcp.McpServerVersionService.State;
import com.daquv.quvi.service.mcp.McpServerVersionService.Status;
import com.daquv.quvi.service.mcp.McpServerVersionService.VersionDetail;
import com.daquv.quvi.service.mcp.McpServerVersionService.VersionHead;
import com.daquv.quvi.service.mcp.McpServerVersionService.WebhookTarget;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.McpToolDiscoveryService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.McpToolRegistry.Discovered;
import com.daquv.quvi.service.mcp.McpToolRegistry.SkipReason;
import com.daquv.quvi.service.mcp.McpToolRegistry.Skipped;
import com.daquv.quvi.service.mcp.RemoteMcpServerService;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;
import com.daquv.quvi.service.mcp.webhook.WebhookDefinition;
import com.daquv.quvi.service.mcp.webhook.WebhookDefinition.Header;
import com.daquv.quvi.service.mcp.webhook.WebhookSendResult;
import com.daquv.quvi.service.mcp.webhook.WebhookSender;
import com.daquv.quvi.service.mcp.webhook.WebhookUsageSource.Usage;
import com.daquv.quvi.service.mcp.webhook.WebhookUsages;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent changes the MCP Servers and Webhooks only through a card a Universe Admin or System Admin
 * presses, on the same requests the MCP Servers screen makes: a change is an MCP Server Version request that, with approval
 * on, another person approves (never the requester); the OAuth client secret and a Webhook's secret header value are typed
 * by the person on the card, are saved outside MCP Server Version and never appear in what the agent reads or gets back;
 * linking a server's tools to a node is not on the card. The screen's buttons go the same way: a connection test and a
 * body preview store nothing and never POST to a Webhook; refreshing tools, a Webhook test send and restoring an earlier
 * MCP Server Version happen only on the press, through the services the screen calls.
 *
 * Rule: MC-I9, MC-I12, MC-C11
 */
class McpServersSettingAreaTest {

    private static final String USER = "user1";
    private static final String OTHER = "user2";
    private static final String SECRET = "s3cr3t-Value-0123456789abcdefXYZ";
    private static final String SERVER_JSON = McpServerJson.generate("com.example/docs", "1.0.0", "Doc search",
            "https://mcp.example.com/mcp");
    private static final String OLD_SERVER_JSON = McpServerJson.generate("com.example/docs", "0.9.0", "Doc search",
            "https://old.example.com/mcp");

    private final SettingService settings = mock(SettingService.class);
    private final McpServerVersionService versions = mock(McpServerVersionService.class);
    private final WebhookUsages usages = mock(WebhookUsages.class);
    private final RemoteMcpServerService servers = mock(RemoteMcpServerService.class);
    private final McpConnectivityTester connectivity = mock(McpConnectivityTester.class);
    private final McpToolDiscoveryService discovery = mock(McpToolDiscoveryService.class);
    private final McpToolRegistry registry = mock(McpToolRegistry.class);
    private final WebhookSender sender = mock(WebhookSender.class);
    private final McpServersSettingArea area = new McpServersSettingArea(versions, usages, servers, connectivity,
            discovery, registry, sender);
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(usages.of(anyString())).thenReturn(List.of());
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        when(versions.catalog()).thenReturn(new Catalog(true, List.of()));

        JsonNode data = edit("add", null, Map.of("kind", "mcpServer", "endpoint", "https://mcp.example.com/mcp",
                "name", "com.example/docs", "description", "Doc search", "alias", "docs")).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditResources");
        assertThat(data.path("message").asText()).contains("another Universe Admin or System Admin approves",
                "Agent screen");
        verify(versions, never()).requestRegister(any());
    }

    @Test
    void aPressRegistersAsTheScreenAndTheOauthSecretComesOnlyFromTheCard() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        when(versions.catalog()).thenReturn(new Catalog(true, List.of()));
        ServerView created = mcpServer(5L, "docs", State.PENDING_REGISTRATION, null, pending(1, Kind.REGISTER, USER),
                true, McpAuthMode.OAUTH);
        when(versions.requestRegister(any())).thenReturn(created);
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.PENDING_REGISTRATION, null,
                pending(1, Kind.REGISTER, USER), true, McpAuthMode.OAUTH, true));
        press(Map.of(McpServersSettingArea.OAUTH_CLIENT_SECRET, SECRET));

        JsonNode res = edit("add", null, Map.of("kind", "mcpServer", "serverJson", SERVER_JSON, "alias", "docs",
                "authMode", "OAUTH", "oauthClientId", "quvi", McpServersSettingArea.OAUTH_CLIENT_SECRET, marker()));

        ArgumentCaptor<Request> sent = ArgumentCaptor.forClass(Request.class);
        verify(versions).requestRegister(sent.capture());
        assertThat(sent.getValue().serverJson()).isEqualTo(SERVER_JSON);
        assertThat(sent.getValue().authMode()).isEqualTo(McpAuthMode.OAUTH);
        assertThat(sent.getValue().toString()).doesNotContain(SECRET);
        verify(versions).setOauthClientSecret(5L, SECRET);
        assertThat(res.toString()).doesNotContain(SECRET);
        assertThat(res.path("data").path("result").path("oauthClientSecretSet").asBoolean()).isTrue();
    }

    @Test
    void aSecretPassedAsTextIsRefusedAndNothingIsWritten() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        press(Map.of());

        JsonNode res = edit("update", "5", Map.of(McpServersSettingArea.OAUTH_CLIENT_SECRET, SECRET));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(versions, never()).setOauthClientSecret(anyLong(), anyString());
        verify(versions, never()).requestUpdate(anyLong(), any());
    }

    @Test
    void rotatingOnlyTheOauthSecretMakesNoNewMcpServerVersion() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(1), null, true,
                McpAuthMode.OAUTH));
        press(Map.of(McpServersSettingArea.OAUTH_CLIENT_SECRET, SECRET));

        JsonNode res = edit("update", "5", Map.of(McpServersSettingArea.OAUTH_CLIENT_SECRET, marker()));

        assertThat(res.path("success").asBoolean()).isTrue();
        verify(versions, never()).requestUpdate(anyLong(), any());
        verify(versions).setOauthClientSecret(5L, SECRET);
        assertThat(res.toString()).doesNotContain(SECRET);
    }

    @Test
    void anUpdateIsANewVersionRequestThatKeepsTheStoredFieldsNotGiven() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        ServerView row = mcpServer(5L, "docs", State.ACTIVE, active(1), null, true, McpAuthMode.OAUTH);
        when(versions.detail(5L)).thenReturn(row);
        when(versions.catalog()).thenReturn(new Catalog(true, List.of(row)));

        JsonNode card = edit("update", "5", Map.of("alias", "docs2")).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("message").asText()).contains("version in use stays");
        verify(versions, never()).requestUpdate(anyLong(), any());

        press(Map.of());
        edit("update", "5", Map.of("alias", "docs2"));

        ArgumentCaptor<Request> sent = ArgumentCaptor.forClass(Request.class);
        verify(versions).requestUpdate(eq(5L), sent.capture());
        assertThat(sent.getValue().alias()).isEqualTo("docs2");
        assertThat(sent.getValue().serverJson()).isEqualTo(SERVER_JSON);
        assertThat(sent.getValue().oauthClientId()).isEqualTo("quvi");
        assertThat(sent.getValue().authMode()).isEqualTo(McpAuthMode.OAUTH);
    }

    @Test
    void withApprovalOnTheRequesterCannotApproveTheirOwnRequestButAnotherAdminCan() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(1),
                pending(2, Kind.UPDATE, USER), true, McpAuthMode.NONE));
        press(Map.of());

        JsonNode own = edit("approve", "5", Map.of("revision", 2));

        assertThat(own.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(versions, never()).approve(anyLong(), anyInt());

        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(1),
                pending(2, Kind.UPDATE, OTHER), true, McpAuthMode.NONE));
        when(versions.approve(5L, 2)).thenReturn(Optional.of(mcpServer(5L, "docs", State.ACTIVE, active(2), null,
                true, McpAuthMode.NONE)));

        JsonNode theirs = edit("approve", "5", Map.of("revision", 2));

        assertThat(theirs.path("success").asBoolean()).isTrue();
        verify(versions).approve(5L, 2);
    }

    @Test
    void aPressDecidesOnlyTheRequestItsCardShowed() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(1),
                pending(4, Kind.DELETE, OTHER), true, McpAuthMode.NONE));
        press(Map.of());

        JsonNode approve = edit("approve", "5", Map.of("revision", 3));
        JsonNode reject = edit("reject", "5", Map.of("revision", 3));
        JsonNode unbound = edit("approve", "5", Map.of());

        assertThat(approve.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(approve.path("error").path("message").asText()).contains("r4");
        assertThat(reject.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(unbound.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        verify(versions, never()).approve(anyLong(), anyInt());
        verify(versions, never()).reject(anyLong(), anyInt(), any());
    }

    @Test
    void theRoleTheScreenRequiresIsRequiredToReadAndToChange() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        press(Map.of());

        JsonNode write = edit("disable", "5", Map.of());
        JsonNode read = read();

        assertThat(write.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(read.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(versions, never()).setEnabled(anyLong(), anyBoolean());
        verify(versions, never()).catalog();
    }

    @Test
    void aWebhookSecretHeaderValueIsTypedOnTheCardAndNeverEntersTheDefinition() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        WebhookDefinition definition = new WebhookDefinition("Routine", "Fires a routine", "https://hooks.example.com/x",
                List.of(new Header("Authorization", null, true)), "{\"text\": \"{{event.name}}\"}");
        ServerView hook = webhook(9L, "routine", definition, List.of());
        when(versions.detail(9L)).thenReturn(hook);
        when(versions.webhook(9L)).thenReturn(new WebhookTarget(9L, "routine", true, definition, null));

        JsonNode valueInHeaders = edit("update", "9", Map.of("headers",
                List.of(Map.of("name", "Authorization", "value", "Bearer abc", "secret", true))));
        assertThat(valueInHeaders.path("error").path("message").asText()).contains("treat it as exposed");

        JsonNode card = edit("update", "9", Map.of(McpServersSettingArea.SECRET_HEADER_NAME, "Authorization",
                McpServersSettingArea.SECRET_HEADER_VALUE, marker())).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("secretFields").toString()).contains(McpServersSettingArea.SECRET_HEADER_VALUE);

        press(Map.of(McpServersSettingArea.SECRET_HEADER_VALUE, SECRET));
        JsonNode res = edit("update", "9", Map.of(McpServersSettingArea.SECRET_HEADER_NAME, "authorization",
                McpServersSettingArea.SECRET_HEADER_VALUE, marker()));

        verify(versions).setWebhookSecrets(9L, Map.of("Authorization", SECRET));
        verify(versions, never()).requestUpdate(anyLong(), any());
        assertThat(res.toString()).doesNotContain(SECRET);
    }

    @Test
    void aSecretHeaderNotDeclaredByTheDefinitionIsRefused() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        WebhookDefinition definition = new WebhookDefinition("Routine", "Fires a routine", "https://hooks.example.com/x",
                List.of(new Header("X-Env", "prod", false)), "{\"text\": \"{{event.name}}\"}");
        when(versions.detail(9L)).thenReturn(webhook(9L, "routine", definition, List.of()));
        when(versions.webhook(9L)).thenReturn(new WebhookTarget(9L, "routine", true, definition, null));
        press(Map.of(McpServersSettingArea.SECRET_HEADER_VALUE, SECRET));

        JsonNode res = edit("update", "9", Map.of(McpServersSettingArea.SECRET_HEADER_NAME, "X-Token",
                McpServersSettingArea.SECRET_HEADER_VALUE, marker()));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(versions, never()).setWebhookSecrets(anyLong(), anyMap());
    }

    @Test
    void aChangePastTheShownLengthIsStillVisibleOnTheCard() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        String body = "{\"text\": \"" + "x".repeat(200) + "\"}";
        WebhookDefinition definition = new WebhookDefinition("Routine", "Fires a routine", "https://hooks.example.com/x",
                List.of(), body);
        when(versions.detail(9L)).thenReturn(webhook(9L, "routine", definition, List.of()));
        when(versions.webhook(9L)).thenReturn(new WebhookTarget(9L, "routine", true, definition, null));

        JsonNode card = edit("update", "9", Map.of("bodyTemplate",
                "{\"text\": \"" + "x".repeat(200) + "\", \"rows\": \"{{rows.json}}\"}"));

        JsonNode change = card.path("data").path("changes").get(0);
        assertThat(change.path("from").asText()).isNotEqualTo(change.path("to").asText())
                .doesNotContain("{{rows.json}}");
        assertThat(change.path("to").asText()).contains("{{rows.json}}");
    }

    @Test
    void linkingToolsToANodeIsNotOnTheCard() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(1), null, false,
                McpAuthMode.NONE));
        press(Map.of());

        JsonNode field = edit("update", "5", Map.of("tools", List.of("docs__search")));

        assertThat(field.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(versions, never()).requestUpdate(anyLong(), any());
    }

    @Test
    void readingShowsWhetherASecretIsStoredNeverItsValue() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        ServerView server = mcpServer(5L, "docs", State.ACTIVE, active(1), null, true, McpAuthMode.OAUTH, true);
        WebhookDefinition definition = new WebhookDefinition("Routine", "Fires a routine", "https://hooks.example.com/x",
                List.of(new Header("Authorization", null, true)), "{\"text\": \"{{event.name}}\"}");
        when(versions.catalog()).thenReturn(new Catalog(true, List.of(server,
                webhook(9L, "routine", definition, List.of("Authorization")))));
        when(versions.detail(5L)).thenReturn(server);
        when(servers.grantCount(5L)).thenReturn(3L);

        JsonNode value = read().path("data").path("body").path("value");

        assertThat(value.path("approvalRequired").asBoolean()).isTrue();
        JsonNode rows = value.path("servers");
        assertThat(rows.get(0).path("oauthClientSecretSet").asBoolean()).isTrue();
        assertThat(rows.get(0).path("grantCount").asLong()).isEqualTo(3L);
        assertThat(rows.get(1).has("grantCount")).isFalse();
        assertThat(rows.get(0).path("serverJson").asText()).isEqualTo(SERVER_JSON);
        assertThat(rows.get(1).path("secretHeadersStored").toString()).contains("Authorization");
        assertThat(rows.get(1).path("headers").get(0).has("value")).isFalse();
    }

    @Test
    void aConnectionEvalRunsTheScreensTesterAndNeverPostsToAWebhook() {
        RemoteMcpServer docs = entity(5L, "docs", McpTransport.HTTP);
        when(servers.findById(5L)).thenReturn(docs);
        RemoteMcpServer routine = entity(9L, "routine", McpTransport.WEBHOOK);
        when(servers.findById(9L)).thenReturn(routine);
        when(connectivity.test(docs)).thenReturn(ConnectivityTestResult.okWithWarning("2 tools", "1 unusable", 12));

        @SuppressWarnings("unchecked")
        Map<String, Object> stored = (Map<String, Object>) area.test(null, "connection", "5", Map.of());

        assertThat(stored).containsEntry("ok", true).containsEntry("warning", "1 unusable");
        assertThatThrownBy(() -> area.test(null, "connection", "9", Map.of()))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("op send");
        verify(connectivity, never()).test(routine);

        RemoteMcpServer draft = entity(null, "docs", McpTransport.HTTP);
        when(versions.draft(any())).thenReturn(draft);
        when(connectivity.test(draft)).thenReturn(ConnectivityTestResult.fail("connection refused", 3));

        @SuppressWarnings("unchecked")
        Map<String, Object> unsaved = (Map<String, Object>) area.test(null, "connection", null,
                Map.of("endpoint", "https://mcp.example.com/mcp", "alias", "docs"));

        assertThat(unsaved).containsEntry("ok", false).containsEntry("message", "connection refused");
        ArgumentCaptor<Request> sent = ArgumentCaptor.forClass(Request.class);
        verify(versions).draft(sent.capture());
        assertThat(sent.getValue().endpoint()).isEqualTo("https://mcp.example.com/mcp");
        assertThatThrownBy(() -> area.test(null, "connection", null, Map.of("kind", "webhook",
                "endpoint", "https://hooks.example.com/x"))).isInstanceOf(SettingRefusal.class);
        verify(discovery, never()).refresh(any(RemoteMcpServer.class));
    }

    @Test
    void aBodyPreviewReportsATemplateProblemAsItsResult() {
        @SuppressWarnings("unchecked")
        Map<String, Object> good = (Map<String, Object>) area.test(null, "webhookPreview", null,
                Map.of("bodyTemplate", "{\"text\": \"{{event.name}}\"}"));
        @SuppressWarnings("unchecked")
        Map<String, Object> bad = (Map<String, Object>) area.test(null, "webhookPreview", null,
                Map.of("bodyTemplate", "{\"text\": "));

        assertThat(good).containsEntry("ok", true).containsKey("body");
        assertThat(bad).containsEntry("ok", false).containsKey("error");
        verify(sender, never()).testStored(anyLong());
    }

    @Test
    void aRowDetailShowsItsHistoryAndThisInstancesToolsOrAWebhooksUsages() {
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(2), null, true,
                McpAuthMode.NONE));
        when(versions.versions(5L)).thenReturn(List.of(version(2, Kind.UPDATE, Status.ACTIVE, SERVER_JSON, null),
                version(1, Kind.REGISTER, Status.SUPERSEDED, OLD_SERVER_JSON, null)));
        when(registry.discovered(5L)).thenReturn(new Discovered(3,
                List.of(new Skipped("bad tool", SkipReason.NAME_CHARACTERS, 0))));
        WebhookDefinition definition = new WebhookDefinition("Routine", "Fires a routine", "https://hooks.example.com/x",
                List.of(), "{\"text\": \"{{event.name}}\"}");
        when(versions.detail(9L)).thenReturn(webhook(9L, "routine", definition, List.of()));
        when(versions.versions(9L)).thenReturn(List.of(version(1, Kind.REGISTER, Status.ACTIVE, null, definition)));
        when(usages.of("routine")).thenReturn(List.of(new Usage("MCP Event", "Daily check", USER, null, null, 200)));

        JsonNode server = JsonMappers.DEFAULT.valueToTree(area.detail(null, "5"));
        JsonNode hook = JsonMappers.DEFAULT.valueToTree(area.detail(null, "9"));

        assertThat(server.path("versions").size()).isEqualTo(2);
        assertThat(server.path("versions").get(1).path("server").asText()).contains("old.example.com");
        assertThat(server.path("tools").path("registered").asInt()).isEqualTo(3);
        assertThat(server.path("tools").path("note").asText()).contains("This instance");
        assertThat(hook.has("tools")).isFalse();
        assertThat(hook.path("usages").get(0).path("name").asText()).isEqualTo("Daily check");
        assertThatThrownBy(() -> area.detail(null, "x")).isInstanceOf(SettingRefusal.class);
    }

    @Test
    void eachVersionInTheHistoryCarriesItsWholeDefinition_aSecretHeaderByNameOnly() {
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(2), null, true,
                McpAuthMode.NONE));
        when(versions.versions(5L)).thenReturn(List.of(version(2, Kind.UPDATE, Status.ACTIVE, SERVER_JSON, null)));
        when(registry.discovered(5L)).thenReturn(new Discovered(0, List.of()));
        WebhookDefinition definition = new WebhookDefinition("Routine", "Fires a routine", "https://hooks.example.com/x",
                List.of(new Header("Authorization", null, true), new Header("X-Team", "ops", false)),
                "{\"text\": \"{{event.name}}\"}");
        when(versions.detail(9L)).thenReturn(webhook(9L, "routine", definition, List.of("Authorization")));
        when(versions.versions(9L)).thenReturn(List.of(version(1, Kind.REGISTER, Status.ACTIVE, null, definition)));

        JsonNode server = JsonMappers.DEFAULT.valueToTree(area.detail(null, "5")).path("versions").get(0);
        JsonNode hook = JsonMappers.DEFAULT.valueToTree(area.detail(null, "9")).path("versions").get(0);

        assertThat(server.path("serverJson").asText()).isEqualTo(SERVER_JSON);
        assertThat(server.path("authMode").asText()).isEqualTo("NONE");
        assertThat(hook.path("webhook").path("bodyTemplate").asText()).contains("{{event.name}}");
        assertThat(hook.path("webhook").path("headers").get(0).path("secret").asBoolean()).isTrue();
        assertThat(hook.path("webhook").path("headers").get(0).path("value").isNull()).isTrue();
        assertThat(hook.toString()).doesNotContain(SECRET);
    }

    @Test
    void aServerJsonIsReadBeforeSavingAsTheFormDoes_andTheListCarriesTheCallbackUrl() {
        McpServerVersionService.Preview read = new McpServerVersionService.Preview(null, "com.example/docs", "1.0.0", null,
                "Doc search", "https://mcp.example.com/mcp", List.of());
        when(versions.preview(SERVER_JSON)).thenReturn(read);
        @SuppressWarnings("unchecked")
        Map<String, Object> preview = (Map<String, Object>) area.test(null, "serverJson", null,
                Map.of("serverJson", SERVER_JSON));
        assertThat(preview).containsEntry("name", "com.example/docs").containsEntry("endpoint", "https://mcp.example.com/mcp")
                .containsEntry("error", null);
        assertThatThrownBy(() -> area.test(null, "serverJson", "5", Map.of("serverJson", SERVER_JSON)))
                .isInstanceOf(SettingRefusal.class);
        verify(connectivity, never()).test(any());

        McpOAuthService oauth = mock(McpOAuthService.class);
        when(oauth.callbackUrl()).thenReturn("https://quvi.example.com/mcp/oauth/callback");
        when(versions.catalog()).thenReturn(new Catalog(false, List.of()));
        McpServersSettingArea withOauth = new McpServersSettingArea(versions, usages, servers, connectivity, discovery,
                registry, sender, oauth);
        JsonNode value = JsonMappers.DEFAULT.valueToTree(withOauth.read(null));
        assertThat(value.path("oauthCallbackUrl").asText()).isEqualTo("https://quvi.example.com/mcp/oauth/callback");
    }

    @Test
    void refreshingToolsHappensOnlyOnThePressAndAFailedCallIsAResult() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(1), null, true,
                McpAuthMode.NONE));
        when(registry.discovered(5L)).thenReturn(new Discovered(2, List.of()));
        RemoteMcpServer docs = entity(5L, "docs", McpTransport.HTTP);
        when(servers.findById(5L)).thenReturn(docs);

        JsonNode card = edit("run", "5", Map.of()).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("message").asText()).contains("this instance", "Agent node");
        verify(discovery, never()).refresh(any(RemoteMcpServer.class));

        press(Map.of());
        JsonNode ok = edit("run", "5", Map.of());
        assertThat(ok.path("data").path("result").path("refreshed").asBoolean()).isTrue();
        verify(discovery).refresh(docs);

        when(discovery.refresh(docs)).thenThrow(new McpToolClient.McpClientException("unreachable"));
        JsonNode failed = edit("run", "5", Map.of());
        assertThat(failed.path("data").path("result").path("refreshed").asBoolean()).isFalse();
        assertThat(failed.path("data").path("result").path("note").asText()).contains("previous tool list stays");
    }

    @Test
    void aWebhookTestSendGoesOutOnlyOnThePressAndOnlyForAWebhook() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        WebhookDefinition definition = new WebhookDefinition("Routine", "Fires a routine", "https://hooks.example.com/x",
                List.of(new Header("Authorization", null, true)), "{\"text\": \"{{event.name}}\"}");
        when(versions.detail(9L)).thenReturn(webhook(9L, "routine", definition, List.of("Authorization")));
        when(versions.webhook(9L)).thenReturn(new WebhookTarget(9L, "routine", true, definition, null));
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(1), null, true,
                McpAuthMode.NONE));
        when(sender.testStored(9L)).thenReturn(new WebhookSendResult(true, 204, 40, null, null));

        JsonNode card = edit("send", "9", Map.of()).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("message").asText()).contains("real POST", "https://hooks.example.com/x");
        verify(sender, never()).testStored(anyLong());

        press(Map.of());
        JsonNode res = edit("send", "9", Map.of());
        JsonNode toServer = edit("send", "5", Map.of());

        assertThat(res.path("data").path("result").path("status").asInt()).isEqualTo(204);
        verify(sender).testStored(9L);
        assertThat(toServer.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        when(versions.detail(9L)).thenReturn(webhook(9L, "routine", definition, List.of()));
        JsonNode unset = edit("send", "9", Map.of());
        assertThat(unset.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(sender).testStored(9L);
    }

    // MCP Server 를 되돌리는 길은 하나다 — Resources Version 의 op restore(view history 의 entryId). 영역 자신은 revision 으로
    // 되돌리지 않는다.
    @Test
    void theAreaItselfTakesNoRevisionRestore() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        when(versions.detail(5L)).thenReturn(mcpServer(5L, "docs", State.ACTIVE, active(2), null, true,
                McpAuthMode.NONE));

        JsonNode res = edit("restore", "5", Map.of("revision", 1));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(versions, never()).requestRestore(anyLong(), anyInt(), any());
    }

    // ── helpers ──

    private void press(Map<String, String> secrets) {
        state.setConfirmCardApply(true);
        state.setCardSecrets(secrets);
    }

    private static Map<String, Object> marker() {
        return Map.of("secret", true);
    }

    private JsonNode edit(String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "mcpServers");
        args.put("op", op);
        if (id != null) args.put("id", id);
        args.put("values", values);
        args.put("confirm", true);
        return run(ToolName.EDIT_RESOURCES.wire(), args);
    }

    private JsonNode read() throws Exception {
        return run(ToolName.READ_RESOURCES.wire(), Map.of("area", "mcpServers"));
    }

    private JsonNode run(String tool, Map<String, Object> args) throws Exception {
        SettingAreas areas = new SettingAreas(List.of(area));
        String out = ToolName.READ_RESOURCES.matches(tool)
                ? new ReadSettingAreasHandler(settings, areas).execute(state, tool, args)
                : new EditSettingAreasHandler(settings, areas).execute(state, tool, args);
        return JsonMappers.DEFAULT.readTree(out);
    }

    private static RemoteMcpServer entity(Long id, String alias, McpTransport transport) {
        RemoteMcpServer s = new RemoteMcpServer();
        s.setId(id);
        s.setAlias(alias);
        s.setTransport(transport);
        s.setEnabled(true);
        return s;
    }

    private static VersionDetail version(int revision, Kind kind, Status status, String serverJson,
                                         WebhookDefinition webhook) {
        VersionHead head = new VersionHead(revision, kind, status, null, null, OTHER, null, null, null, null, false,
                false);
        return new VersionDetail(head, serverJson, webhook == null ? "docs" : "routine", McpAuthMode.NONE, null, null,
                null, webhook);
    }

    private static VersionHead active(int revision) {
        return new VersionHead(revision, Kind.REGISTER, Status.ACTIVE, "1.0.0", null, OTHER, null, OTHER, null, null,
                false, false);
    }

    private static VersionHead pending(int revision, Kind kind, String by) {
        return new VersionHead(revision, kind, Status.PENDING, "1.0.0", null, by, null, null, null, null, false,
                USER.equals(by));
    }

    private static ServerView mcpServer(Long id, String alias, State state, VersionHead active, VersionHead pending,
                                        boolean approval, McpAuthMode auth) {
        return mcpServer(id, alias, state, active, pending, approval, auth, false);
    }

    private static ServerView mcpServer(Long id, String alias, State state, VersionHead active, VersionHead pending,
                                        boolean approval, McpAuthMode auth, boolean secretSet) {
        boolean oauth = auth == McpAuthMode.OAUTH;
        return new ServerView(id, alias, "com.example/docs", null, "Doc search", "https://mcp.example.com/mcp", auth,
                oauth ? "https://idp.example.com" : null, oauth ? "quvi" : null, null, secretSet, state == State.ACTIVE,
                null, state, active, pending, SERVER_JSON, approval, false, null, List.of());
    }

    private static ServerView webhook(Long id, String alias, WebhookDefinition d, List<String> stored) {
        return new ServerView(id, alias, d.name(), null, d.description(), d.url(), McpAuthMode.NONE, null, null, null,
                false, true, null, State.ACTIVE, active(1), null, null, true, true, d, stored);
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
