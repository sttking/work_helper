package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.OAuthClientUnnamed;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.oauth.McpOAuthService;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.words.Words;

/**
 * 그 사람이 MCP Server 마다 쓰는 자기 것 — 개인 키 서버의 키(비밀은 확인 카드의 입력칸에만)와, 동의로 붙는 서버의 연결(다시 연결할 주소·끊기).
 * 누구나 자기 것만이다: 사람은 이 턴을 연 계정이고 다른 사람을 가리키는 인자가 없다. 키와 토큰은 어느 읽기에도 없다. 그 사람이 만나지 않는
 * 서버는 등록되지 않은 것과 같다.
 */
@Component
class MyMcpCredentialsArea implements SettingArea {

    private static final String KEY = "key";

    private final Accounts accounts;
    private final McpServers servers;
    private final McpOAuthService grants;
    private final Memberships memberships;
    private final PcRoute.Source pcRoutes;

    MyMcpCredentialsArea(Accounts accounts, McpServers servers, McpOAuthService grants, Memberships memberships,
                         PcRoute.Source pcRoutes) {
        this.accounts = accounts;
        this.servers = servers;
        this.grants = grants;
        this.memberships = memberships;
        this.pcRoutes = pcRoutes;
    }

    @Override
    public String name() {
        return "my-mcp-credentials";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "The signed-in person's own way into each MCP Server; the id is the server's name, always their own. For a "
                + "server they sign in to: whether it is connected and, when its token says, as which account; op test "
                + "returns connectUrl with no card, a link that connects it or connects it again as another account - give "
                + "the person the whole link; what is connected now stays until they finish; op delete disconnects it. For "
                + "a server that takes a key per person: whether one is stored, save or replace it (op set, typed into "
                + "the card), or delete it";
    }

    @Override
    public String screen() {
        return "MCP Servers, my key and connection";
    }

    @Override
    public boolean mayRead(String person) {
        return accounts.usable(person).isPresent();
    }

    @Override
    public boolean mayEdit(String person) {
        return mayRead(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("set", "delete", "test");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.secret(KEY, "set: the person's own API key for the server, typed into the card"));
    }

    @Override
    public Object read(String person) {
        Map<String, String> stored = stored(person);
        List<Map<String, Object>> out = new ArrayList<>();
        for (McpServer s : met(person)) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("server", s.name());
            if (s.authMode() == McpAuthMode.PERSONAL_KEY) {
                one.put("keyStored", stored.containsKey(s.name()));
                if (stored.containsKey(s.name())) {
                    one.put("updatedAt", stored.get(s.name()));
                }
            } else if (consented(s)) {
                Optional<McpOAuthService.Connection> connection = grants.connection(person, s.url());
                one.put("connected", connection.isPresent());
                connection.map(McpOAuthService.Connection::account).ifPresent(a -> one.put("account", a));
            } else {
                continue;
            }
            out.add(one);
        }
        return out;
    }

    /** 새로 동의할 주소 — 아무것도 바꾸지 않는다. 지금 연결은 그 사람이 그 주소에서 끝까지 갈 때 갈린다. */
    @Override
    public Object test(String person, SettingEdit edit) {
        McpServer server = consentedServer(person, server(edit)).orElseThrow(() -> SettingRefusal.invalid(
                "No MCP Server " + server(edit) + " is connected by signing in to it"));
        PcRoute route = edit.sessionId() == null || !server.viaPc() ? null : pcRoutes.of(edit.sessionId(), person);
        try (PcRoute.Scope scope = PcRoute.along(route)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("connectUrl", grants.reconnect(person, server.url()));
            out.put("opensOnceWithinMinutes", McpOAuthService.CONSENT_TICKET_TTL_MIN);
            out.put("next", "Give the person the whole link. To connect as another account than the one their browser is "
                    + "signed in with there, they open it in a private window. Nothing changes until they finish.");
            return out;
        } catch (OAuthClientUnnamed e) {
            throw SettingRefusal.precondition(e.getMessage());
        }
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        String server = server(edit);
        Optional<McpServer> consented = consentedServer(person, server);
        if ("delete".equals(edit.op()) && consented.isPresent()) {
            McpOAuthService.Connection now = grants.connection(person, consented.get().url())
                    .orElseThrow(() -> SettingRefusal.precondition("You are not connected to " + server
                            + ". Nothing was written."));
            return new SettingPlan(server, List.of(change("connection", now.account() == null ? CardValue.word("connected")
                    : CardValue.word("connectedAs", "account", now.account()), CardValue.word("disconnected"))), null,
                    Words.say("card.warning.my-mcp-credentials.disconnect", "server", server))
                    .leading(Words.say("card.lead.my-mcp-credentials.delete.disconnect", "target", server));
        }
        boolean has = stored(person).containsKey(server);
        if ("delete".equals(edit.op())) {
            if (!has) {
                throw SettingRefusal.precondition("No key of yours is stored for " + server + ". Nothing was written.");
            }
            return new SettingPlan(server, List.of(change(KEY, CardValue.word("stored"), CardValue.word("deleted"))), null,
                    Words.say("card.warning.my-mcp-credentials.delete", "server", server));
        }
        if (servers.attachable().stream().noneMatch(s -> s.name().equals(server) && s.authMode() == McpAuthMode.PERSONAL_KEY)) {
            throw SettingRefusal.invalid("No MCP Server " + server + " takes a key of your own");
        }
        if (!SettingEdit.isSecretMarker(edit.value(KEY))) {
            throw SettingRefusal.missing("'key' is required: pass {\"secret\": true} and the person types it into the card");
        }
        return SettingPlan.of(server, List.of(change(KEY, has ? CardValue.word("stored") : null,
                edit.secretFrom(KEY))));
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        String server = server(edit);
        try {
            if ("delete".equals(edit.op())) {
                Optional<McpServer> consented = consentedServer(person, server);
                if (consented.isPresent()) {
                    return grants.disconnect(person, consented.get().url()) ? "disconnected" : "was not connected";
                }
                servers.deleteMyCredential(person, server);
                return "deleted";
            }
            if (!secrets.has(KEY)) {
                throw SettingRefusal.precondition("the key input of the card was empty. Nothing was written.");
            }
            servers.saveMyCredential(person, server, secrets.get(KEY));
            return "saved";
        } catch (McpServers.Refused e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
    }

    private List<McpServer> met(String person) {
        Set<String> off = memberships.restrictions(person, null).serversOff();
        return servers.attachable().stream().filter(s -> !off.contains(s.name())).toList();
    }

    private Optional<McpServer> consentedServer(String person, String name) {
        return met(person).stream().filter(s -> s.name().equals(name) && consented(s)).findFirst();
    }

    private static boolean consented(McpServer server) {
        return server.authMode() == McpAuthMode.OAUTH && !server.quringIssued();
    }

    private Map<String, String> stored(String person) {
        Map<String, String> out = new LinkedHashMap<>();
        for (McpServersApi.PersonalCredentialSummary c : servers.listMyCredentials(person)) {
            out.put(c.serverName(), c.updatedAt());
        }
        return out;
    }

    private static String server(SettingEdit edit) {
        if (edit.id() == null) {
            throw SettingRefusal.missing("'id' (the server's name) is required");
        }
        return edit.id();
    }
}
