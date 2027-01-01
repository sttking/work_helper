package com.daquv.quviagent.areas.settings;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changed;
import static com.daquv.quviagent.areas.AreaSupport.command;
import static com.daquv.quviagent.areas.AreaSupport.flag;
import static com.daquv.quviagent.areas.AreaSupport.has;
import static com.daquv.quviagent.areas.AreaSupport.list;
import static com.daquv.quviagent.areas.AreaSupport.require;
import static com.daquv.quviagent.areas.AreaSupport.requireId;
import static com.daquv.quviagent.areas.AreaSupport.text;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.remotedir.SealedAccounts;
import com.daquv.quviagent.toolscreen.ToolScreens;
import com.daquv.quviagent.words.Words;

/** 설정 화면의 MCP Server 탭 — 등록(주소를 먼저 읽어 본다)·묻고 쓰기 바꾸기·내리기. 권한 {@code quring.mcp-server.register}. */
@Component
class McpServersArea implements SettingArea {

    private static final String SEALED = "sealed";

    private final McpServers servers;
    private final SealedAccounts sealed;
    private final PcRoute.Source pcRoutes;
    private final ToolScreens screens;

    /** 등록한 뒤 모델이 읽는 답 — 등록한 서버와, 화면을 만들지 물어볼 도구. */
    record Registered(Object server, List<ToolScreens.Candidate> toolsWithoutScreen, String next) {
    }

    McpServersArea(McpServers servers, PcRoute.Source pcRoutes, ToolScreens screens, SealedAccounts sealed) {
        this.sealed = sealed;
        this.screens = screens;
        this.servers = servers;
        this.pcRoutes = pcRoutes;
    }

    private PcRoute routeOf(String person, SettingEdit edit) {
        return edit.sessionId() == null ? null : pcRoutes.of(edit.sessionId(), person);
    }

    @Override
    public String name() {
        return "mcp-servers";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SETTINGS;
    }

    @Override
    public String summary() {
        return "MCP Servers attached for every conversation and app: register one from its address (it is read first), "
                + "change whether it asks before its writes, or remove it. Changing an address or name is a remove and a new add. The id is the server's name";
    }

    @Override
    public String screen() {
        return "Deployment settings, MCP Servers";
    }

    @Override
    public boolean mayRead(String person) {
        return servers.mayRegister(person);
    }

    @Override
    public boolean mayEdit(String person) {
        return servers.mayRegister(person);
    }

    @Override
    public Set<String> ops() {
        return Set.of("add", "update", "delete");
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("address", "string", "add only: the MCP Server's http(s) address exactly as the person gave it — several servers of it, for when one is down, go in this one field separated by commas or spaces, the preferred first; it is read first and a step that fails is returned with what to do. When this server cannot reach it and this conversation has 「PC 경유 네트워크」 on, it is read through the PC and registered as reached only that way"),
                SettingField.of("name", "string", "add only: 1-32 lowercase letters, digits or '-'; the name the server suggests when left out"),
                SettingField.of("asksBeforeWrites", "boolean", "true only when the person says the server itself asks before each call that changes something; this server cannot know it"),
                SettingField.of("clientId", "string", "add only, and only when the server's authorization server takes neither client registration nor client metadata documents (the reading says so): the id of a client the person registered there in advance. Its redirect address must be this deployment's address followed by /api/mcp-oauth/callback"),
                SettingField.secret("clientSecret", "add only: that client's secret, typed into the card; leave it out for a public client, or when `sealed` brings it"),
                SettingField.of(SEALED, "string", "add only, with clientId instead of clientSecret, so that nobody types it: the id (20 hexadecimal digits) of the secret a command on a server attached to this conversation printed within the last hour, encrypted to this server's public key (an age recipient, GET /api/servers/account-recipient on this server's address)"),
                SettingField.of("scope", "string", "add only, with clientId: the scopes to ask for, space separated; blank asks for none"));
    }

    @Override
    public Object read(String person) {
        return guard(() -> servers.list(person));
    }

    @Override
    public SettingPlan plan(String person, SettingEdit edit) {
        List<ConfirmCard.Change> changes = list();
        switch (edit.op()) {
            case "add" -> {
                McpServersApi.McpServerProbe probe = guard(() -> servers.probeFrom(routeOf(person, edit), person,
                        require(edit, "address")));
                if (!probe.registrable()) {
                    throw SettingRefusal.precondition("The address cannot be registered yet. Nothing was registered. "
                            + "Tell the person which step stopped and what to do:\n"
                            + String.join("\n", McpProbeAdvice.stepLines(probe)));
                }
                String name = has(edit, "name") ? text(edit, "name") : probe.suggestedName();
                if (name == null) {
                    throw SettingRefusal.missing("The server suggests no name — ask the person for one (1-32 lowercase "
                            + "letters, digits or '-') and call again with 'name'.");
                }
                guard(() -> {
                    servers.checkName(name);
                    return null;
                });
                changes.add(change("name", null, name));
                changes.add(change("address", null, probe.address()));
                if (probe.serverName() != null) {
                    changes.add(change("serverName", null, probe.serverName()));
                }
                changes.add(change("calledWith", null, !probe.quringIssued() ? CardValue.word("calledWith.grant")
                        : probe.scopes().isEmpty() ? CardValue.word("calledWith.minted")
                        : CardValue.word("calledWith.mintedScopes", "scopes", String.join(", ", probe.scopes()))));
                if (probe.reachedViaPc()) {
                    changes.add(change("reached", null, CardValue.word("reached.pc")));
                }
                boolean preRegistered = preRegistered(edit, probe);
                if (preRegistered) {
                    changes.add(change("clientId", null, text(edit, "clientId")));
                    if (has(edit, "scope")) {
                        changes.add(change("scope", null, text(edit, "scope")));
                    }
                }
                changes.add(change("asksBeforeWrites", null, asks(flag(edit, "asksBeforeWrites"))));
                String effect = Words.say("card.effect.mcp-servers.add");
                if (has(edit, SEALED)) {
                    SealedAccounts.OpenedClient read = openClient(person, edit, probe);
                    changes.add(change("clientSecret", null, CardValue.word("secretReadEncrypted", "host", read.host())));
                    effect += " " + Words.say("card.effect.mcp-servers.sealed", "host", read.host(), "command",
                            command(read.command()));
                }
                String warning = String.join(" ", probe.steps().stream().filter(s -> "warning".equals(s.state()))
                        .map(McpServersArea::warning).toList());
                return new SettingPlan(name, changes, effect,
                        warning.isEmpty() ? null : warning);
            }
            case "update" -> {
                McpServersApi.McpServer now = find(person, edit);
                changed(changes, "asksBeforeWrites", asks(now.asksBeforeWrites()), asks(flag(edit, "asksBeforeWrites")));
                return SettingPlan.of(now.name(), changes);
            }
            case "delete" -> {
                McpServersApi.McpServer now = find(person, edit);
                changes.add(change("mcpServer", now.name() + " (" + now.address() + ")", CardValue.word("deleted")));
                return new SettingPlan(now.name(), changes, Words.say("card.effect.mcp-servers.delete"),
                        Words.say("card.warning.mcp-servers.delete") + (now.toolScreens() == 0 ? "" : " "
                                + Words.say("card.warning.mcp-servers.screens", "count", now.toolScreens())));
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        }
    }

    @Override
    public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
        return guard(() -> switch (edit.op()) {
            case "add" -> {
                PcRoute route = routeOf(person, edit);
                McpServersApi.McpServerProbe probe = servers.probeFrom(route, person, require(edit, "address"));
                String name = has(edit, "name") ? text(edit, "name") : probe.suggestedName();
                if (preRegistered(edit, probe)) {
                    SealedAccounts.OpenedClient read = has(edit, SEALED) ? openClient(person, edit, probe) : null;
                    McpServersApi.McpServerInput input = new McpServersApi.McpServerInput(name, probe.address(),
                            flag(edit, "asksBeforeWrites"), "OAUTH", null, null,
                            read == null ? secrets.get("clientSecret") : read.clientSecret(), text(edit, "clientId"), null,
                            text(edit, "scope"));
                    yield registered(person, route, name, read == null ? servers.registerFrom(route, person, input)
                            : servers.registerFrom(route, person, input, read.host(), read.callId()));
                }
                yield registered(person, route, name, servers.registerFrom(route, person, name, probe.address(),
                        flag(edit, "asksBeforeWrites")));
            }
            case "update" -> servers.edit(person, requireId(edit), flag(edit, "asksBeforeWrites"));
            case "delete" -> {
                servers.remove(person, requireId(edit));
                yield "removed";
            }
            default -> throw SettingRefusal.invalid("not a write of this area");
        });
    }

    private static CardValue asks(boolean server) {
        return server ? CardValue.word("asksBeforeWrites.server") : CardValue.word("asksBeforeWrites.here");
    }

    private static String warning(McpServersApi.ProbeStep step) {
        String key = "card.warning.mcpProbe." + step.id() + "." + step.code();
        return Words.has(key) ? Words.say(key, "detail", step.detail())
                : step.id() + " — " + step.code() + (step.detail() == null ? "" : " (" + step.detail() + ")");
    }

    private Registered registered(String person, PcRoute route, String name, Object server) {
        List<ToolScreens.Candidate> tools = screens.candidates(person, name, route);
        String ask = "pick up to three a person would use often and whose result is a list or a record worth a screen, and "
                + "ask the person once with AskUserQuestion whether to make a Tool Screen for them. Only ask: make none "
                + "unless they say so, and do not ask again if they decline.";
        String next = tools == null
                ? "Its tools cannot be read yet, usually because this person has not consented to the server. Once its tools "
                        + "are here, look among those that only read and have no screen: " + ask
                : tools.isEmpty() ? null : "From toolsWithoutScreen, " + ask;
        return new Registered(server, tools == null ? List.of() : tools, next);
    }

    // 이 서버가 토큰을 내는 서버에는 미리 등록한 client 가 쓰이지 않는다 — 화면도 그때는 보내지 않는다.
    private static boolean preRegistered(SettingEdit edit, McpServersApi.McpServerProbe probe) {
        if (!has(edit, "clientId")) {
            if (has(edit, "clientSecret") || has(edit, SEALED) || has(edit, "scope")) {
                throw SettingRefusal.missing("'clientSecret', 'sealed' and 'scope' go with 'clientId'");
            }
            return false;
        }
        if (has(edit, "clientSecret") && has(edit, SEALED)) {
            throw SettingRefusal.invalid("Give 'sealed' or 'clientSecret', not both");
        }
        // A text for this field names no address, and this secret goes to whatever address is registered.
        if (edit.readOn().containsKey("clientSecret")) {
            throw SettingRefusal.invalid("This area takes an encrypted secret through 'sealed', whose text names the address and "
                    + "the client it is for");
        }
        if (probe.quringIssued()) {
            throw SettingRefusal.invalid("This server takes tokens this server mints, so it uses no pre-registered "
                    + "client — call again without 'clientId'");
        }
        return true;
    }

    // The secret goes to the authorization server the address names, so a text made for one address and client opens for no other.
    private SealedAccounts.OpenedClient openClient(String person, SettingEdit edit, McpServersApi.McpServerProbe probe) {
        SealedAccounts.OpenedClient read = sealed.openClient(edit.sessionId(), person, text(edit, SEALED))
                .orElseThrow(() -> SettingRefusal.invalid("no command this person ran on an attached server in this conversation "
                        + "within the last hour printed a client's secret with that id which this server can open. Run the "
                        + "command again"));
        if (!read.address().equals(probe.address()) || !read.clientId().equals(text(edit, "clientId"))) {
            throw SettingRefusal.invalid("the encrypted secret is for the client '" + read.clientId() + "' at " + read.address()
                    + ", not for this registration. Nothing was registered");
        }
        return read;
    }

    private McpServersApi.McpServer find(String person, SettingEdit edit) {
        String id = requireId(edit);
        return guard(() -> servers.list(person)).stream().filter(s -> s.name().equals(id)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("no MCP Server of that name"));
    }

    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (McpServers.Refused e) {
            throw e.status() == 403 ? SettingRefusal.forbidden(e.getMessage()) : SettingRefusal.invalid(e.getMessage());
        }
    }
}
