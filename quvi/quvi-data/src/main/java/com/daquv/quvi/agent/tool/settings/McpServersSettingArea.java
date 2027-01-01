package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.mcp.McpConnectivityTester;
import com.daquv.quvi.service.mcp.McpServerJson;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.Request;
import com.daquv.quvi.service.mcp.McpServerVersionService.ServerView;
import com.daquv.quvi.service.mcp.McpServerVersionService.State;
import com.daquv.quvi.service.mcp.McpServerVersionService.VersionDetail;
import com.daquv.quvi.service.mcp.McpServerVersionService.VersionHead;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.McpToolDiscoveryService;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.RemoteMcpServerService;
import com.daquv.quvi.service.mcp.webhook.WebhookDefinition;
import com.daquv.quvi.service.mcp.webhook.WebhookDefinition.Header;
import com.daquv.quvi.service.mcp.webhook.WebhookSendResult;
import com.daquv.quvi.service.mcp.webhook.WebhookSender;
import com.daquv.quvi.service.mcp.webhook.WebhookTemplate;
import com.daquv.quvi.service.mcp.webhook.WebhookUsageSource;
import com.daquv.quvi.service.mcp.webhook.WebhookUsages;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MCP Servers 화면 — 원격 MCP Server 와 Webhook 의 등록·새 MCP Server Version·되돌리기·삭제 요청, 켬/끔, 승인·반려, MCP Server
 * Version 밖의 비밀(OAuth client secret, Webhook 비밀 헤더 값), 그리고 화면의 단추들: 연결 시험·본문 미리보기(시험), tool 재발견
 * ({@code run})·Webhook 시험 발송({@code send}). 화면의 quvi controller 가 부르는 service 를 같은 순서로 부른다.
 *
 * <p>함정: node 에 tool 을 다는 일은 여기 두지 않는다({@link AgentNodesSettingArea}) — 서버를 더해도 agent 가 닿는 곳은 그 연결
 * 전에는 넓어지지 않는다.
 */
@Component
public class McpServersSettingArea implements SettingArea {

    static final String MCP_SERVER = "mcpServer";
    static final String WEBHOOK = "webhook";
    static final String OAUTH_CLIENT_SECRET = "oauthClientSecret";
    static final String SECRET_HEADER_NAME = "secretHeaderName";
    static final String SECRET_HEADER_VALUE = "secretHeaderValue";
    // 화면의 손 등록 폼이 채워 두는 값과 같다.
    private static final String DEFAULT_VERSION = "1.0.0";
    private static final String SET_SECRETS = "Set each secret header's value with op update, one per call, with "
            + "secretHeaderName + secretHeaderValue.";

    private static final Pattern WEBHOOK_ALIAS = Pattern.compile("[A-Za-z0-9_-]{1,100}");
    private static final Pattern TOOL_ALIAS = Pattern.compile("[A-Za-z0-9_-]+");

    private static final Set<String> MCP_ADD = Set.of("kind", "serverJson", "name", "version", "description",
            "endpoint", "alias", "authMode", "oauthIssuer", "oauthClientId", "oauthScopes", "memo", OAUTH_CLIENT_SECRET);
    private static final Set<String> MCP_UPDATE = Set.of("kind", "serverJson", "alias", "authMode", "oauthIssuer",
            "oauthClientId", "oauthScopes", "memo", OAUTH_CLIENT_SECRET);
    private static final Set<String> WEBHOOK_FIELDS = Set.of("kind", "name", "description", "alias", "url", "headers",
            "bodyTemplate", "memo", SECRET_HEADER_NAME, SECRET_HEADER_VALUE);
    private static final Set<String> HEADER_KEYS = Set.of("name", "value", "secret");
    private static final Set<String> CONNECTION_DRAFT = Set.of("kind", "serverJson", "name", "endpoint", "alias");

    static final String CONNECTION = "connection";
    static final String WEBHOOK_PREVIEW = "webhookPreview";
    static final String SERVER_JSON = "serverJson";

    private final McpServerVersionService versions;
    private final WebhookUsages webhookUsages;
    private final RemoteMcpServerService servers;
    private final McpConnectivityTester connectivity;
    private final McpToolDiscoveryService discovery;
    private final McpToolRegistry registry;
    private final WebhookSender webhookSender;
    // null 이면 목록에 callback 주소를 싣지 않는다.
    private final McpOAuthService oauth;

    public McpServersSettingArea(McpServerVersionService versions, WebhookUsages webhookUsages,
                                 RemoteMcpServerService servers, McpConnectivityTester connectivity,
                                 McpToolDiscoveryService discovery, McpToolRegistry registry,
                                 WebhookSender webhookSender) {
        this(versions, webhookUsages, servers, connectivity, discovery, registry, webhookSender, null);
    }

    @Autowired
    public McpServersSettingArea(McpServerVersionService versions, WebhookUsages webhookUsages,
                                 RemoteMcpServerService servers, McpConnectivityTester connectivity,
                                 McpToolDiscoveryService discovery, McpToolRegistry registry,
                                 WebhookSender webhookSender, McpOAuthService oauth) {
        this.oauth = oauth;
        this.versions = versions;
        this.webhookUsages = webhookUsages;
        this.servers = servers;
        this.connectivity = connectivity;
        this.discovery = discovery;
        this.registry = registry;
        this.webhookSender = webhookSender;
    }

    @Override
    public String name() {
        return "mcpServers";
    }

    @Override
    public String summary() {
        return "Remote MCP Servers and Webhooks this deployment connects to: register, new MCP Server Version, delete, "
                + "on/off, approve or reject a pending request, their secrets, refresh an MCP Server's tools (run) and a "
                + "Webhook's test send (send); view history and op restore put back an earlier one. ReadResources with "
                + "id: its version history, each version with the whole definition it holds, and its discovered tools or "
                + "a Webhook's usages. The value carries the OAuth callback URL an MCP Server's authorization server "
                + "registers for this server, and an OAuth MCP Server's row the number of people who connected an account "
                + "(grantCount).";
    }

    @Override
    public String screen() {
        return "MCP Servers screen";
    }

    @Override
    public Set<String> ops() {
        return new LinkedHashSet<>(List.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE, SettingEdit.ENABLE,
                SettingEdit.DISABLE, SettingEdit.APPROVE, SettingEdit.REJECT, SettingEdit.RUN, SettingEdit.SEND));
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("kind", "string").oneOf(List.of(MCP_SERVER, WEBHOOK)).requiredOnAdd()
                        .note("add only; a registration never changes kind later"),
                SettingField.of("serverJson", "string").note("MCP Server: the MCP Registry server.json text. On add, "
                        + "instead of name/version/description/endpoint; on update, the whole new server.json "
                        + "(ReadResources shows the one in use)"),
                SettingField.of("name", "string").note("MCP Server add without serverJson: the server.json name "
                        + "(namespace/name). Webhook: its name (required on add)"),
                SettingField.of("version", "string").note("MCP Server add without serverJson; default 1.0.0"),
                SettingField.of("description", "string").note("MCP Server add without serverJson. Webhook: its "
                        + "description (required on add)"),
                SettingField.of("endpoint", "string").note("MCP Server add without serverJson: the streamable-http URL"),
                SettingField.of("alias", "string").note("MCP Server: prefix of its tool names (letters, digits, _, -, "
                        + "at most " + McpToolRegistry.MAX_ALIAS_LENGTH + ", no __), derived from the name when left "
                        + "out on add. Webhook: required, the name other features pick it by (letters, digits, _, -, "
                        + "at most 100)"),
                SettingField.of("authMode", "string").oneOf(List.of(McpAuthMode.NONE.name(), McpAuthMode.OAUTH.name()))
                        .note("MCP Server only; default NONE"),
                SettingField.of("oauthIssuer", "string").note("MCP Server with authMode OAUTH"),
                SettingField.of("oauthClientId", "string").note("MCP Server with authMode OAUTH"),
                SettingField.of("oauthScopes", "string").note("MCP Server with authMode OAUTH, space-separated"),
                SettingField.secret(OAUTH_CLIENT_SECRET).note("MCP Server with authMode OAUTH. Outside MCP Server "
                        + "Version: takes effect at once, without approval"),
                SettingField.of("url", "string").note("Webhook: https only, no user info (required on add)"),
                SettingField.of("headers", "array").note("Webhook: replaces the whole list. Items {name, value} for a "
                        + "fixed header, {name, secret: true} for a secret header (never a value: set it with "
                        + "secretHeaderName + secretHeaderValue). Authorization, Proxy-Authorization and Cookie must be "
                        + "secret"),
                SettingField.of("bodyTemplate", "string").note("Webhook: the JSON body POSTed (required on add); "
                        + "placeholders {{event.name}}, {{subscription.id}}, {{fired_at}}, {{rows.count}}, "
                        + "{{rows.json}}, {{notification.subject}}, {{notification.text}}"),
                SettingField.of(SECRET_HEADER_NAME, "string").note("Webhook: the secret header whose value this call "
                        + "sets — one per call, with secretHeaderValue"),
                SettingField.secret(SECRET_HEADER_VALUE).note("Webhook: the value of secretHeaderName. Outside MCP "
                        + "Server Version: takes effect at once, without approval"),
                SettingField.of("memo", "string").note("add or update with approval on: a note to the approver"),
                SettingField.of("revision", "integer").note("approve and reject (required there): pending.revision "
                        + "from ReadResources — the request you decide; a press finding another pending request is "
                        + "refused"),
                SettingField.of("note", "string").note("reject only: why"));
    }

    @Override
    public Object read(SettingScope scope) {
        McpServerVersionService.Catalog catalog = versions.catalog();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ServerView s : catalog.servers()) {
            // 목록은 server.json 을 싣지 않는다 — update 가 그것을 고쳐 쓰므로 상세에서 받는다.
            rows.add(row(s.webhook() ? s : versions.detail(s.id())));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("approvalRequired", catalog.approvalRequired());
        if (oauth != null) out.put("oauthCallbackUrl", oauth.callbackUrl());
        out.put("servers", rows);
        return out;
    }

    @Override
    public Object detail(SettingScope scope, String id) {
        ServerView s = find(id);
        Map<String, Object> out = row(s);
        out.put("versions", versions.versions(s.id()).stream().map(v -> version(v, s.webhook())).toList());
        if (s.webhook()) {
            out.put("usages", webhookUsages.of(s.alias()).stream().map(McpServersSettingArea::usage).toList());
        } else {
            out.put("tools", tools(registry.discovered(s.id())));
        }
        return out;
    }

    @Override
    public Map<String, String> tests() {
        Map<String, String> tests = new LinkedHashMap<>();
        tests.put(CONNECTION, "Connects to an MCP Server as the screen's Test button does (initialize and tools/list, "
                + "without OAuth credentials) and reports whether it answers and which listed tools a node could not "
                + "use. id: a stored MCP Server; or values {serverJson} or {endpoint, alias, name} for one not saved. "
                + "Stores nothing and changes no tool list. Not for a Webhook: its test is EditResources op send.");
        tests.put(SERVER_JSON, "Reads a server.json before it is saved, as the screen's form does beside it: values "
                + "{serverJson}. Returns its name, version, title, description and endpoint with warnings, or why it is "
                + "refused (error). Saves nothing and connects nowhere.");
        tests.put(WEBHOOK_PREVIEW, "Fills a Webhook body template (values {bodyTemplate}) with sample values and "
                + "returns the JSON body it would POST, or why the template is refused. Sends nothing.");
        return tests;
    }

    @Override
    public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        return switch (test == null ? "" : test) {
            case CONNECTION -> connection(id, values);
            case WEBHOOK_PREVIEW -> webhookPreview(id, values);
            case SERVER_JSON -> serverJsonPreview(id, values);
            default -> SettingArea.super.test(scope, test, id, values);
        };
    }

    private Map<String, Object> connection(String id, Map<String, Object> values) {
        RemoteMcpServer server;
        if (id != null) {
            if (!values.isEmpty()) {
                throw SettingRefusal.invalid("connection tests a stored MCP Server (id) or values for one not saved, "
                        + "not both.");
            }
            server = server(id);
            // 연결 시험은 initialize 를 POST 한다 — Webhook URL 에 그것이 한 번 발송으로 닿는다.
            if (server.getTransport() == McpTransport.WEBHOOK) {
                throw SettingRefusal.invalid(server.getAlias() + " is a Webhook; a connection test would POST to its "
                        + "URL as a send. Its test is EditResources op send.");
            }
        } else {
            requireOnly(values, CONNECTION_DRAFT, "test connection");
            if (WEBHOOK.equals(text(values, "kind"))) {
                throw SettingRefusal.invalid("A Webhook is not connection-tested; its test is EditResources op send.");
            }
            String serverJson = text(values, "serverJson");
            String endpoint = trimmed(text(values, "endpoint"));
            if (serverJson == null && endpoint == null) {
                throw SettingRefusal.missing("connection takes id of a stored MCP Server, or values serverJson or "
                        + "endpoint (with alias or name to check the tool names).");
            }
            if (serverJson != null) parsedOrRefused(serverJson);
            server = versions.draft(new Request(serverJson, trimmed(text(values, "name")), null, null, endpoint,
                    trimmed(text(values, "alias")), McpAuthMode.NONE, null, null, null, null, null));
        }
        ConnectivityTestResult r = connectivity.test(server);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tested", id != null ? server.getAlias() + " (stored, id " + id + ")" : "values (not saved)");
        out.put("ok", r.ok());
        out.put("message", r.message());
        if (r.warning() != null) out.put("warning", r.warning());
        out.put("latencyMs", r.latencyMs());
        return out;
    }

    private Map<String, Object> serverJsonPreview(String id, Map<String, Object> values) {
        if (id != null) {
            throw SettingRefusal.invalid("serverJson takes values {serverJson}, not id; ReadResources with id shows a "
                    + "stored MCP Server's server.json.");
        }
        requireOnly(values, Set.of(SERVER_JSON), "test serverJson");
        if (!values.containsKey(SERVER_JSON)) throw SettingRefusal.missing("serverJson takes values {serverJson}");
        McpServerVersionService.Preview p = versions.preview(text(values, SERVER_JSON));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", p.error());
        out.put("name", p.name());
        out.put("version", p.version());
        out.put("title", p.title());
        out.put("description", p.description());
        out.put("endpoint", p.endpoint());
        out.put("warnings", p.warnings());
        return out;
    }

    private static Map<String, Object> webhookPreview(String id, Map<String, Object> values) {
        if (id != null) {
            throw SettingRefusal.invalid("webhookPreview takes values {bodyTemplate}, not id; ReadResources shows a stored "
                    + "Webhook's bodyTemplate.");
        }
        requireOnly(values, Set.of("bodyTemplate"), "test webhookPreview");
        if (!values.containsKey("bodyTemplate")) throw SettingRefusal.missing("webhookPreview takes values {bodyTemplate}");
        WebhookTemplate.Preview p = WebhookTemplate.preview(text(values, "bodyTemplate"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", p.error() == null);
        if (p.error() != null) out.put("error", p.error());
        else out.put("body", p.body());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Draft d = draft(scope, edit);
        String lead = "lead.mcpServers." + (d.lead() == null ? edit.op() : d.lead());
        return SettingPlan.of(d.target(), d.changes()).lead(Said.of(lead, "target", d.target()))
                .effect(d.effect()).warning(d.warning()).forAgent(d.forAgent());
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Draft d = draft(scope, edit);
        String headerSecret = d.secretHeaderName() == null ? null : secrets.get(SECRET_HEADER_VALUE);
        if (headerSecret != null && (headerSecret.indexOf('\r') >= 0 || headerSecret.indexOf('\n') >= 0)) {
            throw SettingRefusal.invalid("secretHeaderValue holds a line break; a header value cannot — nothing was "
                    + "changed.");
        }
        Long id = d.id();
        switch (edit.op()) {
            case SettingEdit.ADD -> id = versions.requestRegister(d.request()).id();
            case SettingEdit.UPDATE -> {
                if (d.request() != null) versions.requestUpdate(id, d.request());
            }
            case SettingEdit.DELETE -> {
                return versions.requestDelete(id).map(this::row).orElseGet(() -> deleted(d.id()));
            }
            case SettingEdit.ENABLE, SettingEdit.DISABLE -> {
                return row(versions.setEnabled(id, SettingEdit.ENABLE.equals(edit.op())));
            }
            case SettingEdit.APPROVE -> {
                return versions.approve(id, d.row().pending().revision()).map(this::row).orElseGet(() -> deleted(d.id()));
            }
            case SettingEdit.REJECT -> {
                return row(versions.reject(id, d.row().pending().revision(), edit.text("note")));
            }
            case SettingEdit.RUN -> {
                return refreshed(d.row());
            }
            case SettingEdit.SEND -> {
                return sent(d.row(), webhookSender.testStored(id));
            }
            default -> throw SettingRefusal.invalid("op " + edit.op() + " is not taken here");
        }
        // 비밀은 정의 요청이 선 뒤 따로 — 화면과 같은 순서다. 새 비밀 헤더는 그 요청(대기 정의)에 선언돼 있어야 받힌다.
        if (d.oauthSecret()) versions.setOauthClientSecret(id, secrets.get(OAUTH_CLIENT_SECRET));
        if (headerSecret != null) versions.setWebhookSecrets(id, Map.of(d.secretHeaderName(), headerSecret));
        return row(versions.detail(id));
    }

    // ── 판정 ──

    /**
     * plan 과 apply 가 같은 판정을 거친다 — apply 는 누른 사람으로 다시 잰다.
     *
     * @param lead    그 op 의 문장 하나로 말할 수 없을 때 {@code lead.mcpServers.} 뒤의 이름. 아니면 null
     * @param request 정의가 바뀌면 그 요청, 비밀만 바꾸면 null
     */
    private record Draft(Long id, ServerView row, Said target, List<Change> changes, String lead, Said effect,
                         Said warning, String forAgent, Request request, boolean oauthSecret,
                         String secretHeaderName) {

        static Draft of(ServerView row, List<Change> changes, Said effect) {
            return new Draft(row.id(), row, targetOf(row.webhook(), row.alias()), changes, null, effect, null, null,
                    null, false, null);
        }

        Draft lead(String key) {
            return new Draft(id, row, target, changes, key, effect, warning, forAgent, request, oauthSecret,
                    secretHeaderName);
        }

        Draft warning(Said sentences) {
            return new Draft(id, row, target, changes, lead, effect, sentences, forAgent, request, oauthSecret,
                    secretHeaderName);
        }
    }

    private static Said targetOf(boolean webhook, String name) {
        return Said.of(webhook ? "target.mcpServers.webhook" : "target.mcpServers.mcpServer", "name", name);
    }

    private Draft draft(SettingScope scope, SettingEdit edit) {
        return switch (edit.op()) {
            case SettingEdit.ADD -> add(edit);
            case SettingEdit.UPDATE -> update(edit, find(edit));
            case SettingEdit.DELETE -> delete(edit, find(edit));
            case SettingEdit.ENABLE, SettingEdit.DISABLE -> onOff(edit, find(edit));
            case SettingEdit.APPROVE, SettingEdit.REJECT -> decide(scope, edit, find(edit));
            case SettingEdit.RUN -> refresh(edit, find(edit));
            case SettingEdit.SEND -> send(edit, find(edit));
            default -> throw SettingRefusal.invalid("op " + edit.op() + " is not taken here");
        };
    }

    private Draft add(SettingEdit edit) {
        String kind = edit.text("kind");
        if (kind == null) {
            throw SettingRefusal.missing("kind is required on add: " + MCP_SERVER + " or " + WEBHOOK);
        }
        McpServerVersionService.Catalog catalog = versions.catalog();
        boolean approval = catalog.approvalRequired();
        String alias = trimmed(edit.text("alias"));
        if (alias != null) requireAliasFree(catalog, alias, null);
        if (WEBHOOK.equals(kind)) {
            requireOnly(edit, WEBHOOK_FIELDS, "a Webhook");
            for (String f : List.of("name", "description", "alias", "url", "bodyTemplate")) {
                if (trimmed(edit.text(f)) == null) {
                    throw SettingRefusal.missing(f + " is required to add a Webhook (name, description, alias, url, "
                            + "bodyTemplate)");
                }
            }
            requireWebhookAlias(alias);
            WebhookDefinition definition = definition(edit, null);
            String header = secretHeader(edit, definition.secretHeaderNames());
            List<Change> changes = new ArrayList<>();
            changes.add(Change.of("alias", null, alias));
            addWebhookChanges(changes, null, definition);
            memo(changes, edit);
            Said unset = unsetSecrets(definition, Set.of(), header);
            return new Draft(null, null, targetOf(true, alias), changes, approval ? "addRequest" : null,
                    Said.all(Said.of(approval ? "effect.mcpServers.addWebhookRequest" : "effect.mcpServers.addWebhook"),
                            Said.of("effect.mcpServers.pickedByAlias"), headerNote(header)),
                    unset, unset == null ? null : SET_SECRETS,
                    new Request(null, null, null, null, null, alias, McpAuthMode.NONE, null, null, null,
                            edit.text("memo"), definition), false, header);
        }
        if (!MCP_SERVER.equals(kind)) {
            throw SettingRefusal.invalid("kind is " + MCP_SERVER + " or " + WEBHOOK + ", not `" + kind + "`");
        }
        requireOnly(edit, MCP_ADD, "an MCP Server");
        String serverJson = edit.text("serverJson");
        String name = trimmed(edit.text("name"));
        String version = trimmed(edit.text("version"));
        String description = trimmed(edit.text("description"));
        String endpoint = trimmed(edit.text("endpoint"));
        if (serverJson != null) {
            for (String f : List.of("name", "version", "description", "endpoint")) {
                if (edit.has(f)) {
                    throw SettingRefusal.invalid(f + " is read from serverJson when serverJson is given — pass one "
                            + "or the other");
                }
            }
        } else {
            if (version == null) version = DEFAULT_VERSION;
            if (name == null || description == null || endpoint == null) {
                throw SettingRefusal.missing("Without serverJson, name, description and endpoint are required "
                        + "(version defaults to " + DEFAULT_VERSION + ")");
            }
            serverJson = McpServerJson.generate(name, version, description, endpoint);
        }
        McpServerJson.Parsed parsed = parsedOrRefused(serverJson);
        if (alias != null) requireToolAlias(alias);
        McpAuthMode auth = authMode(edit, McpAuthMode.NONE);
        requireOauthFieldsFit(edit, auth);
        List<Change> changes = new ArrayList<>();
        serverJsonChanges(changes, null, serverJson);
        changes.add(Change.of("alias", null, alias == null ? CardValue.word("value.alias.derived") : alias));
        changes.add(Change.of("authMode", null, CardValue.code("authMode", auth)));
        for (String f : List.of("oauthIssuer", "oauthClientId", "oauthScopes")) {
            if (edit.has(f)) changes.add(Change.of(f, null, edit.text(f)));
        }
        memo(changes, edit);
        Said effect = Said.all(Said.of(approval ? "effect.mcpServers.addRequest" : "effect.mcpServers.add"),
                Said.of("effect.mcpServers.linkNeeded"), oauthNote(edit));
        Request request = new Request(serverJson, null, null, null, null, alias, auth,
                trimmed(edit.text("oauthIssuer")), trimmed(edit.text("oauthClientId")),
                trimmed(edit.text("oauthScopes")), edit.text("memo"), null);
        return new Draft(null, null, targetOf(false, alias != null ? alias : parsed.name()), changes,
                approval ? "addRequest" : null, effect, null, null, request, edit.has(OAUTH_CLIENT_SECRET), null);
    }

    private Draft update(SettingEdit edit, ServerView row) {
        if (edit.has("kind") && !kindOf(row).equals(edit.text("kind"))) {
            throw SettingRefusal.invalid(row.alias() + " is " + article(row) + "; a registration never changes kind. "
                    + "Add a new " + edit.text("kind") + " instead.");
        }
        return row.webhook() ? updateWebhook(edit, row) : updateMcpServer(edit, row);
    }

    private Draft updateMcpServer(SettingEdit edit, ServerView row) {
        for (String f : List.of("name", "version", "description", "endpoint")) {
            if (edit.has(f)) {
                throw SettingRefusal.invalid(f + " of an MCP Server is changed inside its serverJson on update — "
                        + "pass the whole new serverJson (ReadResources shows the one in use)");
            }
        }
        requireOnly(edit, MCP_UPDATE, "an MCP Server");
        String serverJson = edit.has("serverJson") ? edit.text("serverJson") : row.serverJson();
        McpAuthMode auth = authMode(edit, row.authMode() == null ? McpAuthMode.NONE : row.authMode());
        requireOauthFieldsFit(edit, auth);
        String alias = edit.has("alias") ? trimmed(edit.text("alias")) : row.alias();
        if (alias == null) throw SettingRefusal.missing("alias cannot be emptied on update");
        if (!alias.equals(row.alias())) {
            requireToolAlias(alias);
            requireAliasFree(versions.catalog(), alias, row.id());
        }
        String issuer = edit.has("oauthIssuer") ? trimmed(edit.text("oauthIssuer")) : row.oauthIssuer();
        String clientId = edit.has("oauthClientId") ? trimmed(edit.text("oauthClientId")) : row.oauthClientId();
        String scopes = edit.has("oauthScopes") ? trimmed(edit.text("oauthScopes")) : row.oauthScopes();
        List<Change> changes = new ArrayList<>();
        if (!Objects.equals(serverJson, row.serverJson())) {
            parsedOrRefused(serverJson);
            serverJsonChanges(changes, row.serverJson(), serverJson);
        }
        diff(changes, "alias", row.alias(), alias);
        if (row.authMode() != auth) {
            changes.add(Change.of("authMode", CardValue.code("authMode", row.authMode()),
                    CardValue.code("authMode", auth)));
        }
        diff(changes, "oauthIssuer", row.oauthIssuer(), issuer);
        diff(changes, "oauthClientId", row.oauthClientId(), clientId);
        diff(changes, "oauthScopes", row.oauthScopes(), scopes);
        Request request = null;
        Said effect = null;
        Said warning = null;
        if (!changes.isEmpty()) {
            requireNoPending(row);
            memo(changes, edit);
            request = new Request(serverJson, null, null, null, null, alias, auth, issuer, clientId, scopes,
                    edit.text("memo"), null);
            effect = newVersionEffect(row);
            if (!alias.equals(row.alias())) {
                warning = Said.of("warn.mcpServers.renamed", "from", row.alias(), "to", alias);
            }
        }
        return new Draft(row.id(), row, targetOf(false, row.alias()), changes, updateLead(row, request),
                Said.all(effect, oauthNote(edit)), warning, null, request, edit.has(OAUTH_CLIENT_SECRET), null);
    }

    private Draft updateWebhook(SettingEdit edit, ServerView row) {
        requireOnly(edit, WEBHOOK_FIELDS, "a Webhook");
        String alias = edit.has("alias") ? trimmed(edit.text("alias")) : row.alias();
        requireWebhookAlias(alias);
        if (!alias.equals(row.alias())) requireAliasFree(versions.catalog(), alias, row.id());
        WebhookDefinition stored = row.webhookDefinition();
        WebhookDefinition next = definition(edit, stored);
        List<Change> changes = new ArrayList<>();
        diff(changes, "alias", row.alias(), alias);
        addWebhookChanges(changes, stored, next);
        if (!changes.isEmpty()) requireNoPending(row);
        // 저장된 값이 받히는 이름은 지금 쓰는 정의와 대기 정의의 비밀 헤더다 — 이 호출의 요청이 서면 그것이 대기 정의가 된다.
        McpServerVersionService.WebhookTarget target = versions.webhook(row.id());
        Set<String> declared = new LinkedHashSet<>();
        if (target.active() != null) declared.addAll(target.active().secretHeaderNames());
        if (!changes.isEmpty()) declared.addAll(next.secretHeaderNames());
        else if (target.pending() != null) declared.addAll(target.pending().secretHeaderNames());
        String header = secretHeader(edit, declared);
        String forAgent = null;
        Request request = null;
        Said effect = null;
        Said warning = null;
        if (!changes.isEmpty()) {
            memo(changes, edit);
            request = new Request(null, null, null, null, null, alias, McpAuthMode.NONE, null, null, null,
                    edit.text("memo"), next);
            Set<String> storedLower = new HashSet<>();
            row.storedSecretHeaders().forEach(n -> storedLower.add(n.toLowerCase(Locale.ROOT)));
            Said unset = unsetSecrets(next, storedLower, header);
            effect = newVersionEffect(row);
            warning = joined(alias.equals(row.alias()) ? null
                    : Said.of("warn.mcpServers.webhookRenamed", "from", row.alias()), unset);
            forAgent = unset == null ? null : SET_SECRETS;
        }
        return new Draft(row.id(), row, targetOf(true, row.alias()), changes, updateLead(row, request),
                Said.all(effect, headerNote(header)), warning, forAgent, request, false, header);
    }

    private Draft delete(SettingEdit edit, ServerView row) {
        requireOnly(edit, Set.of(), "a delete");
        Said effect;
        String to = "value.deleted";
        if (row.state() != State.ACTIVE) {
            if (row.pending() != null && !row.pending().mine()) {
                throw new SettingRefusal(ToolResponse.NOT_AUTHORIZED, row.alias() + " is a registration request "
                        + row.pending().requestedBy() + " made; withdraw it with op reject instead of delete.");
            }
            return Draft.of(row, List.of(registeredTo(row, to)), Said.of("effect.mcpServers.deleteUnapproved"));
        }
        requireNoPending(row);
        if (row.approvalRequired()) {
            to = "value.deletionRequested";
            effect = Said.of("effect.mcpServers.deleteRequest");
        } else {
            effect = deletedNow(row);
        }
        return Draft.of(row, List.of(registeredTo(row, to)), effect).warning(inUse(row))
                .lead(row.approvalRequired() ? "deleteRequest" : null);
    }

    private static Change registeredTo(ServerView row, String word) {
        return Change.named(Said.data(row.alias()), CardValue.word("value.registered"), CardValue.word(word));
    }

    private static Said deletedNow(ServerView row) {
        return Said.of(row.webhook() ? "effect.mcpServers.deleteWebhook" : "effect.mcpServers.deleteServer");
    }

    private Draft onOff(SettingEdit edit, ServerView row) {
        requireOnly(edit, Set.of(), "op " + edit.op());
        boolean enable = SettingEdit.ENABLE.equals(edit.op());
        if (enable && row.state() != State.ACTIVE) {
            throw SettingRefusal.invalid(row.alias() + " is a registration not yet approved, and that cannot be "
                    + "enabled — it would connect before approval. Approve its request first.");
        }
        if (row.enabled() == enable) {
            throw new SettingRefusal(ToolResponse.NO_OP_EDIT, row.alias() + " is already " + (enable ? "on" : "off")
                    + " — nothing to change.");
        }
        String key = (enable ? "effect.mcpServers.enable" : "effect.mcpServers.disable")
                + (row.webhook() ? "Webhook" : "Server");
        return Draft.of(row, List.of(Change.of("enabled", row.enabled(), enable)),
                Said.all(Said.of("effect.mcpServers.outsideVersion"), Said.of(key)));
    }

    private Draft decide(SettingScope scope, SettingEdit edit, ServerView row) {
        boolean approve = SettingEdit.APPROVE.equals(edit.op());
        requireOnly(edit, approve ? Set.of("revision") : Set.of("revision", "note"), "op " + edit.op());
        VersionHead pending = row.pending();
        if (pending == null) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, row.alias() + " has no pending MCP Server "
                    + "Version request to " + edit.op() + ".");
        }
        // 누름은 카드에 보인 요청을 정한다 — 그 사이 다른 요청이 대기에 섰으면 보지 않은 것을 정하게 된다.
        if (!edit.has("revision")) {
            throw SettingRefusal.missing("revision is required: the pending request now is r" + pending.revision()
                    + " (" + pending.kind() + " by " + pending.requestedBy() + ").");
        }
        if (!(edit.value("revision") instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) {
            throw SettingRefusal.invalid("revision is a whole number.");
        }
        if (n.longValue() != pending.revision()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, "r" + n.longValue() + " is not the pending "
                    + "request of " + row.alias() + "; the pending one is r" + pending.revision() + " ("
                    + pending.kind() + " by " + pending.requestedBy() + "). Read ReadResources again before deciding.");
        }
        boolean mine = Objects.equals(scope.userId(), pending.requestedBy());
        String request = "r" + pending.revision() + " " + pending.kind();
        Said effect;
        Said warning = null;
        String lead = null;
        if (approve) {
            if (row.approvalRequired() && mine) {
                throw new SettingRefusal(ToolResponse.NOT_AUTHORIZED, request + " of " + row.alias() + " is your own "
                        + "request; another Universe Admin or System Admin approves it. You may withdraw it with op "
                        + "reject.");
            }
            switch (pending.kind()) {
                case DELETE -> {
                    effect = deletedNow(row);
                    warning = inUse(row);
                    lead = "approveDelete";
                }
                case REGISTER -> effect = Said.all(Said.of("effect.mcpServers.approveRegister"),
                        row.webhook() ? null : Said.of("effect.mcpServers.linkNeeded"));
                default -> effect = Said.of("effect.mcpServers.versionNow");
            }
        } else {
            effect = Said.all(mine ? null : Said.of("effect.request.rejects", "by", pending.requestedBy()),
                    Said.of("effect.request.definitionStays"));
            lead = mine ? "withdraw" : null;
        }
        List<Change> changes = new ArrayList<>();
        changes.add(Change.of("request", CardValue.word("value.request.pendingBy",
                "kind", CardValue.code("request.kind", pending.kind()).said(), "by", pending.requestedBy(),
                "revision", pending.revision()), CardValue.word(approve ? "value.request.approved"
                : mine ? "value.request.withdrawn" : "value.request.rejected")));
        if (approve && pending.kind() != McpServerVersionService.Kind.DELETE) requestedChanges(changes, row, pending);
        if (!approve && edit.has("note")) changes.add(Change.of("note", null, edit.text("note")));
        return Draft.of(row, changes, effect).warning(warning).lead(lead);
    }

    // 승인하는 사람이 무엇을 들이는지 보고 누르게 — 등록이면 그 정의 전부, 수정이면 지금 쓰는 것과 달라지는 칸.
    private void requestedChanges(List<Change> changes, ServerView row, VersionHead pending) {
        VersionDetail asked = versions.versions(row.id()).stream()
                .filter(v -> v.head().revision() == pending.revision()).findFirst().orElse(null);
        if (asked == null) return;
        // 승인된 적 없는 등록의 ServerView 는 지금 쓰는 것이 아니라 그 요청의 칸을 싣는다.
        ServerView now = pending.kind() == McpServerVersionService.Kind.REGISTER ? null : row;
        diff(changes, "alias", now == null ? null : now.alias(), asked.alias());
        if (asked.webhook() != null) {
            addWebhookChanges(changes, now == null ? null : now.webhookDefinition(), asked.webhook());
        } else {
            serverJsonChanges(changes, now == null ? null : now.serverJson(), asked.serverJson());
            if (now == null || now.authMode() != asked.authMode()) {
                changes.add(Change.of("authMode", now == null ? null : CardValue.code("authMode", now.authMode()),
                        CardValue.code("authMode", asked.authMode())));
            }
            diff(changes, "oauthIssuer", now == null ? null : now.oauthIssuer(), asked.oauthIssuer());
            diff(changes, "oauthClientId", now == null ? null : now.oauthClientId(), asked.oauthClientId());
            diff(changes, "oauthScopes", now == null ? null : now.oauthScopes(), asked.oauthScopes());
        }
        diff(changes, "memo", null, pending.memo());
    }

    private Draft refresh(SettingEdit edit, ServerView row) {
        requireOnly(edit, Set.of(), "op run");
        if (row.webhook()) {
            throw SettingRefusal.invalid(row.alias() + " is a Webhook; it has no tools to refresh. Its test is op send.");
        }
        if (!row.enabled()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, row.alias() + " is off"
                    + (row.state() == State.ACTIVE ? "" : " (its registration is not approved)") + "; a disabled MCP "
                    + "Server is not discovered. Enabling it discovers its tools.");
        }
        McpToolRegistry.Discovered now = registry.discovered(row.id());
        return Draft.of(row, List.of(Change.named("tools on this instance", Said.of("item.mcpServers.tools"),
                CardValue.word("value.mcpServers.toolCount", "n", now.registered()),
                CardValue.word("value.mcpServers.rediscovered"))), Said.of("effect.mcpServers.run"));
    }

    private Draft send(SettingEdit edit, ServerView row) {
        requireOnly(edit, Set.of(), "op send");
        if (!row.webhook()) {
            throw SettingRefusal.invalid(row.alias() + " is an MCP Server; op send is a Webhook's test send. Test its "
                    + "connection with op test, test " + CONNECTION + ".");
        }
        WebhookDefinition active = versions.webhook(row.id()).active();
        if (active == null) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, row.alias() + " has no approved definition "
                    + "yet, so there is nothing to send; its registration is approved first.");
        }
        Set<String> storedLower = new HashSet<>();
        row.storedSecretHeaders().forEach(n -> storedLower.add(n.toLowerCase(Locale.ROOT)));
        List<String> unset = active.secretHeaderNames().stream()
                .filter(n -> !storedLower.contains(n.toLowerCase(Locale.ROOT))).toList();
        if (!unset.isEmpty()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, "Secret headers " + unset + " of "
                    + row.alias() + " have no stored value, so nothing would be sent — set each first with op update, "
                    + "secretHeaderName + secretHeaderValue.");
        }
        Said effect = Said.all(Said.of("effect.mcpServers.send", "url", active.url()),
                row.enabled() ? null : Said.of("effect.mcpServers.sendWhileOff"),
                row.pending() == null ? null : Said.of("effect.mcpServers.sendNotPending"));
        return Draft.of(row, List.of(Change.named("test send", Said.of("item.mcpServers.send"), null,
                "POST " + active.url())), effect);
    }

    // ── 칸 ──

    private ServerView find(SettingEdit edit) {
        return find(edit.id());
    }

    private ServerView find(String rawId) {
        Long id = idOf(rawId);
        try {
            return versions.detail(id);
        } catch (BusinessException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND) throw SettingRefusal.notFound("MCP Server or Webhook", rawId);
            throw e;
        }
    }

    private RemoteMcpServer server(String rawId) {
        try {
            return servers.findById(idOf(rawId));
        } catch (BusinessException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND) throw SettingRefusal.notFound("MCP Server or Webhook", rawId);
            throw e;
        }
    }

    private static Long idOf(String rawId) {
        try {
            if (rawId != null) return Long.valueOf(rawId.trim());
        } catch (NumberFormatException e) {
            // 아래에서 없는 id 로 거절한다.
        }
        throw SettingRefusal.notFound("MCP Server or Webhook", String.valueOf(rawId));
    }

    private static void requireOnly(SettingEdit edit, Set<String> allowed, String what) {
        requireOnly(edit.values(), allowed, what);
    }

    private static void requireOnly(Map<String, Object> values, Set<String> allowed, String what) {
        List<String> extra = values.keySet().stream().filter(k -> !allowed.contains(k)).sorted().toList();
        if (!extra.isEmpty()) {
            throw SettingRefusal.invalid(extra + " do not apply to " + what + ". It takes "
                    + (allowed.isEmpty() ? "no values" : allowed.stream().sorted().toList()) + ".");
        }
    }

    private static void requireNoPending(ServerView row) {
        if (row.pending() != null) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, row.alias() + " has a pending request r"
                    + row.pending().revision() + " (" + row.pending().kind() + " by " + row.pending().requestedBy()
                    + "); a server holds one at a time. Approve or reject it first.");
        }
    }

    private static void requireAliasFree(McpServerVersionService.Catalog catalog, String alias, Long selfId) {
        for (ServerView s : catalog.servers()) {
            if (alias.equals(s.alias()) && !s.id().equals(selfId)) {
                throw SettingRefusal.invalid("Alias " + alias + " is taken by " + (s.webhook() ? "Webhook" : "MCP Server")
                        + " id " + s.id() + "; Aliases are unique across MCP Servers and Webhooks.");
            }
        }
    }

    private static void requireToolAlias(String alias) {
        if (alias.length() > McpToolRegistry.MAX_ALIAS_LENGTH || !TOOL_ALIAS.matcher(alias).matches()
                || alias.contains(McpToolRegistry.NAMESPACE_SEPARATOR)) {
            throw SettingRefusal.invalid("An MCP Server alias is letters, digits, _ and -, at most "
                    + McpToolRegistry.MAX_ALIAS_LENGTH + " characters, without __ — it prefixes every tool name the "
                    + "LLM sees: " + alias);
        }
    }

    private static void requireWebhookAlias(String alias) {
        if (alias == null) throw SettingRefusal.missing("A Webhook needs an alias; other features pick it by it");
        if (!WEBHOOK_ALIAS.matcher(alias).matches()) {
            throw SettingRefusal.invalid("A Webhook alias is letters, digits, _ and -, at most 100 characters: " + alias);
        }
    }

    private static McpAuthMode authMode(SettingEdit edit, McpAuthMode fallback) {
        String raw = trimmed(edit.text("authMode"));
        if (raw == null) return fallback;
        try {
            return McpAuthMode.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid("authMode is NONE or OAUTH, not `" + raw + "`");
        }
    }

    // 화면은 OAuth 칸을 OAUTH 일 때만 보인다.
    private static void requireOauthFieldsFit(SettingEdit edit, McpAuthMode auth) {
        if (auth == McpAuthMode.OAUTH) return;
        List<String> given = List.of("oauthIssuer", "oauthClientId", "oauthScopes", OAUTH_CLIENT_SECRET).stream()
                .filter(edit::has).toList();
        if (!given.isEmpty()) {
            throw SettingRefusal.invalid(given + " apply only with authMode OAUTH; this server's authMode is " + auth);
        }
    }

    private static Said oauthNote(SettingEdit edit) {
        return edit.has(OAUTH_CLIENT_SECRET) ? Said.of("effect.mcpServers.oauthSecret") : null;
    }

    private static Said headerNote(String header) {
        return header == null ? null : Said.of("effect.mcpServers.headerSecret", "header", header);
    }

    /** 정의가 그대로면 이 카드는 비밀 값만 바꾼다. */
    private static String updateLead(ServerView row, Request request) {
        return request == null ? "updateSecret" : row.approvalRequired() ? "updateRequest" : null;
    }

    private static Said joined(Said a, Said b) {
        return a == null && b == null ? null : Said.all(a, b);
    }

    /** 정의 칸을 저장된 정의 위에 얹고 정의의 규칙으로 다듬는다. {@code stored} 가 null 이면 add. */
    private static WebhookDefinition definition(SettingEdit edit, WebhookDefinition stored) {
        String url = edit.has("url") ? trimmed(edit.text("url")) : stored == null ? null : stored.url();
        if (url != null && !url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw SettingRefusal.invalid("A Webhook URL is https only: " + url);
        }
        WebhookDefinition raw = new WebhookDefinition(
                edit.has("name") ? edit.text("name") : stored == null ? null : stored.name(),
                edit.has("description") ? edit.text("description") : stored == null ? null : stored.description(),
                url,
                edit.has("headers") ? headers(edit.value("headers")) : stored == null ? List.of() : stored.headersOrEmpty(),
                edit.has("bodyTemplate") ? edit.text("bodyTemplate") : stored == null ? null : stored.bodyTemplate());
        try {
            return raw.normalized();
        } catch (BusinessException e) {
            throw SettingRefusal.invalid("The Webhook definition is refused: " + e.getMessage());
        }
    }

    private static List<Header> headers(Object value) {
        if (!(value instanceof List<?> list)) {
            throw SettingRefusal.invalid("headers is an array of {name, value} or {name, secret: true}");
        }
        List<Header> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m) || !HEADER_KEYS.containsAll(m.keySet()) || !(m.get("name") instanceof String n)) {
                throw SettingRefusal.invalid("Each header is {name, value} or {name, secret: true}, not " + item);
            }
            boolean secret = Boolean.TRUE.equals(m.get("secret"));
            Object v = m.get("value");
            if (secret && v != null && !String.valueOf(v).isBlank()) {
                throw SettingRefusal.invalid("Secret header " + n + " carries no value here — set it with "
                        + "secretHeaderName and secretHeaderValue {\"secret\": true}, typed by the person on the card. "
                        + "The value you passed was not used, but it is now in this conversation — tell the person to "
                        + "treat it as exposed.");
            }
            out.add(new Header(n, secret || v == null ? null : String.valueOf(v), secret));
        }
        return out;
    }

    /** @return 이 호출이 값을 넣을 비밀 헤더의 이름(정의에 적힌 꼴), 없으면 null */
    private static String secretHeader(SettingEdit edit, Iterable<String> declared) {
        boolean named = edit.has(SECRET_HEADER_NAME);
        boolean valued = edit.has(SECRET_HEADER_VALUE);
        if (!named && !valued) return null;
        if (!named || !valued) {
            throw SettingRefusal.missing("secretHeaderName and secretHeaderValue {\"secret\": true} go together");
        }
        String name = trimmed(edit.text(SECRET_HEADER_NAME));
        List<String> names = new ArrayList<>();
        for (String d : declared) {
            if (d.equalsIgnoreCase(name)) return d;
            names.add(d);
        }
        throw SettingRefusal.invalid("secretHeaderName must be a secret header of this Webhook's definition"
                + (names.isEmpty() ? "; it declares none — add one to headers as {name, secret: true}" : ": " + names));
    }

    private static Said unsetSecrets(WebhookDefinition d, Set<String> storedLower, String typedNow) {
        List<String> unset = d.secretHeaderNames().stream()
                .filter(n -> !storedLower.contains(n.toLowerCase(Locale.ROOT)) && !n.equalsIgnoreCase(typedNow))
                .toList();
        return unset.isEmpty() ? null : Said.of("warn.mcpServers.unsetSecrets", "headers", String.join(", ", unset));
    }

    private Said inUse(ServerView row) {
        if (!row.webhook()) return null;
        int n = webhookUsages.of(row.alias()).size();
        return n == 0 ? null : Said.of("warn.mcpServers.inUse", "n", n);
    }

    private static Said newVersionEffect(ServerView row) {
        return Said.of(row.approvalRequired() ? "effect.mcpServers.updateRequest" : "effect.mcpServers.versionNow");
    }

    private static void addWebhookChanges(List<Change> changes, WebhookDefinition from, WebhookDefinition to) {
        diff(changes, "name", from == null ? null : from.name(), to.name());
        diff(changes, "description", from == null ? null : from.description(), to.description());
        diff(changes, "url", from == null ? null : from.url(), to.url());
        diff(changes, "headers", from == null ? null : headersCell(from.headersOrEmpty()),
                headersCell(to.headersOrEmpty()));
        diff(changes, "bodyTemplate", from == null ? null : from.bodyTemplate(), to.bodyTemplate());
    }

    private static void memo(List<Change> changes, SettingEdit edit) {
        if (!changes.isEmpty() && edit.has("memo")) changes.add(Change.of("memo", null, edit.text("memo")));
    }

    private static void diff(List<Change> changes, String field, Object from, Object to) {
        CardValue was = CardValue.of(from);
        CardValue will = CardValue.of(to);
        if (!Objects.equals(was.raw(), will.raw()) && !(isBlank(was.raw()) && isBlank(will.raw()))) {
            changes.add(Change.of(field, was, will));
        }
    }

    // 이름·version·주소는 한 줄로, server.json 의 나머지는 달라지는 칸마다 한 줄 — 요약에 없는 칸이 조용히 바뀌지 않게.
    private static void serverJsonChanges(List<Change> changes, String from, String to) {
        Change summary = Change.named("server.json", Said.of("item.serverJson"),
                from == null ? null : summaryCell(from), summaryCell(to));
        changes.add(Objects.equals(from, to) ? summary.unchanged() : summary);
        Map<String, String> was = leaves(from);
        Map<String, String> will = leaves(to);
        Set<String> paths = new LinkedHashSet<>(will.keySet());
        paths.addAll(was.keySet());
        for (String path : paths) {
            if (!Objects.equals(was.get(path), will.get(path))) {
                changes.add(Change.named("server.json " + path, "description".equals(path) ? Said.of("item.description")
                        : Said.of("item.serverJson.at", "path", path), was.get(path), will.get(path)));
            }
        }
    }

    /** server.json 의 칸마다의 값 — 요약이 말하는 name·version 은 뺀다. 읽지 못하면 비어 있다. */
    private static Map<String, String> leaves(String serverJson) {
        Map<String, String> out = new LinkedHashMap<>();
        if (serverJson == null) return out;
        try {
            leaves(out, "", JsonMappers.DEFAULT.readTree(serverJson));
        } catch (JsonProcessingException e) {
            return Map.of();
        }
        out.remove("name");
        out.remove("version");
        return out;
    }

    private static void leaves(Map<String, String> out, String path, JsonNode node) {
        if (node.isObject() && !node.isEmpty()) {
            node.fields().forEachRemaining(e -> leaves(out, path.isEmpty() ? e.getKey() : path + "." + e.getKey(),
                    e.getValue()));
        } else if (node.isArray() && !node.isEmpty()) {
            for (int i = 0; i < node.size(); i++) leaves(out, path + "[" + (i + 1) + "]", node.get(i));
        } else {
            out.put(path, node.isTextual() ? node.asText() : node.toString());
        }
    }

    private static CardValue summaryCell(String serverJson) {
        McpServerJson.Parsed parsed = parseQuietly(serverJson);
        return parsed == null ? CardValue.word("value.unreadable") : CardValue.of(summary(parsed));
    }

    private static McpServerJson.Parsed parsedOrRefused(String serverJson) {
        try {
            return McpServerJson.parse(serverJson);
        } catch (BusinessException e) {
            throw SettingRefusal.invalid("The server.json is refused: " + e.getMessage());
        }
    }

    private static McpServerJson.Parsed parseQuietly(String serverJson) {
        try {
            return McpServerJson.parse(serverJson);
        } catch (BusinessException e) {
            return null;
        }
    }

    private static String summary(McpServerJson.Parsed p) {
        return p == null ? "(unreadable)" : p.name() + " " + p.version() + " → " + p.endpoint();
    }

    private static CardValue headersCell(List<Header> headers) {
        return CardValue.of(headers.stream().map(h -> h.secret() ? Said.of("value.headers.secret", "name", h.name())
                : Said.of("value.pair", "name", h.name(), "value", String.valueOf(h.value()))).toList());
    }

    private static String kindOf(ServerView row) {
        return row.webhook() ? WEBHOOK : MCP_SERVER;
    }

    private static String article(ServerView row) {
        return row.webhook() ? "a Webhook" : "an MCP Server";
    }

    private static String trimmed(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    // ── 읽기 ──

    // 비밀 값은 서비스의 화면 꼴(ServerView)에도 없다 — 저장됐는지만 옮긴다.
    private Map<String, Object> row(ServerView s) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", String.valueOf(s.id()));
        r.put("kind", kindOf(s));
        r.put("alias", s.alias());
        r.put("name", s.name());
        if (s.title() != null) r.put("title", s.title());
        r.put("description", s.description());
        r.put("enabled", s.enabled());
        r.put("state", s.state());
        if (s.webhook()) {
            WebhookDefinition w = s.webhookDefinition();
            r.put("url", w == null ? s.endpoint() : w.url());
            if (w != null) {
                List<Map<String, Object>> hs = new ArrayList<>();
                for (Header h : w.headersOrEmpty()) {
                    Map<String, Object> hm = new LinkedHashMap<>();
                    hm.put("name", h.name());
                    if (h.secret()) hm.put("secret", true);
                    else hm.put("value", h.value());
                    hs.add(hm);
                }
                r.put("headers", hs);
                r.put("bodyTemplate", w.bodyTemplate());
            }
            r.put("secretHeadersStored", s.storedSecretHeaders());
        } else {
            r.put("endpoint", s.endpoint());
            r.put("authMode", s.authMode());
            if (s.authMode() == McpAuthMode.OAUTH) {
                r.put("oauthIssuer", s.oauthIssuer());
                r.put("oauthClientId", s.oauthClientId());
                r.put("oauthScopes", s.oauthScopes());
                r.put("oauthClientSecretSet", s.oauthClientSecretSet());
                r.put("grantCount", servers.grantCount(s.id()));
            }
            if (s.serverJson() != null) r.put("serverJson", s.serverJson());
        }
        if (s.active() != null) r.put("inUse", head(s.active()));
        if (s.pending() != null) r.put("pending", head(s.pending()));
        return r;
    }

    private static Map<String, Object> head(VersionHead h) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("revision", h.revision());
        m.put("kind", h.kind());
        if (h.version() != null) m.put("version", h.version());
        if (h.status() == McpServerVersionService.Status.PENDING) {
            m.put("requestedBy", h.requestedBy());
            if (h.requestedAt() != null) m.put("requestedAt", String.valueOf(h.requestedAt()));
            m.put("mine", h.mine());
            if (h.memo() != null) m.put("memo", h.memo());
        }
        return m;
    }

    private static Map<String, Object> version(VersionDetail v, boolean webhook) {
        VersionHead h = v.head();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("revision", h.revision());
        m.put("kind", h.kind());
        m.put("status", h.status());
        m.put("alias", v.alias());
        if (h.version() != null) m.put("version", h.version());
        if (webhook) {
            if (v.webhook() != null) m.put("url", v.webhook().url());
            // 정의 전부 — 비밀 헤더는 이름과 표식뿐이다(값은 MCP Server Version 에 없다).
            m.put("webhook", v.webhook());
        } else {
            m.put("server", summary(parseQuietly(v.serverJson())));
            m.put("serverJson", v.serverJson());
            m.put("authMode", v.authMode());
            if (v.authMode() == McpAuthMode.OAUTH) {
                m.put("oauthIssuer", v.oauthIssuer());
                m.put("oauthClientId", v.oauthClientId());
                m.put("oauthScopes", v.oauthScopes());
            }
        }
        if (h.requestedBy() != null) m.put("requestedBy", h.requestedBy());
        if (h.requestedAt() != null) m.put("requestedAt", String.valueOf(h.requestedAt()));
        if (h.decidedBy() != null) m.put("decidedBy", h.decidedBy());
        if (h.decidedAt() != null) m.put("decidedAt", String.valueOf(h.decidedAt()));
        if (h.memo() != null) m.put("memo", h.memo());
        if (h.decisionNote() != null) m.put("note", h.decisionNote());
        if (h.untracked()) m.put("untracked", true);
        if (h.mine()) m.put("mine", true);
        return m;
    }

    private static Map<String, Object> tools(McpToolRegistry.Discovered d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("registered", d.registered());
        if (!d.skipped().isEmpty()) m.put("skipped", d.skipped());
        m.put("note", "This instance's last discovery; other instances discover on their own. A tool reaches an agent "
                + "only on an Agent node a person links it to.");
        return m;
    }

    private static Map<String, Object> usage(WebhookUsageSource.Usage u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", u.source());
        m.put("name", u.name());
        if (u.owner() != null) m.put("owner", u.owner());
        if (u.arguments() != null) m.put("arguments", u.arguments());
        if (u.lastSentAt() != null) m.put("lastSentAt", String.valueOf(u.lastSentAt()));
        if (u.lastStatus() != null) m.put("lastStatus", u.lastStatus());
        return m;
    }

    // 실패는 결과다 — 연결이 안 되면 그 서버의 앞선 tool 목록이 이 instance 에 남는다.
    private Map<String, Object> refreshed(ServerView row) {
        RemoteMcpServer server = servers.findById(row.id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", String.valueOf(row.id()));
        out.put("alias", row.alias());
        try {
            discovery.refresh(server);
            out.put("refreshed", true);
            out.put("tools", tools(registry.discovered(row.id())));
        } catch (McpToolClient.McpClientException e) {
            out.put("refreshed", false);
            out.put("error", e.getMessage());
            out.put("note", "The previous tool list stays on this instance.");
        }
        return out;
    }

    private static Map<String, Object> sent(ServerView row, WebhookSendResult r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", String.valueOf(row.id()));
        out.put("alias", row.alias());
        out.put("ok", r.ok());
        if (r.status() != null) out.put("status", r.status());
        out.put("latencyMs", r.latencyMs());
        if (r.responseHead() != null) out.put("responseHead", r.responseHead());
        if (r.error() != null) out.put("error", r.error());
        return out;
    }

    private static String text(Map<String, Object> values, String field) {
        Object v = values.get(field);
        return v == null ? null : String.valueOf(v);
    }

    private static Map<String, Object> deleted(Long id) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", String.valueOf(id));
        m.put("deleted", true);
        return m;
    }
}
