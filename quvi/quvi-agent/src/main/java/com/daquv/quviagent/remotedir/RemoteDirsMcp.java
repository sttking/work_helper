package com.daquv.quviagent.remotedir;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.pccall.PcCallTokens;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The remote servers MCP Server's tools — the agent reads a conversation's remote servers and asks its maker to attach or
 * detach one; the maker answers on a form the server defines (MCP form elicitation), and the change runs on the app picker's
 * core path ({@link SessionRemoteDirs}).
 *
 * <p>Contract: who calls is the turn value quring gives this server for the maker's own turn ({@link PcCallTokens}); without one
 * nothing is read or changed. The server trusts the client to have put the form to the person, as every MCP server does — the
 * turn value is bound to this server's address, so another server cannot replay one it was given.
 */
@Component
public class RemoteDirsMcp {

    public static final String READ = "ReadRemoteServers";
    public static final String EDIT = "EditRemoteServers";
    static final String INPUT_KEY = "remote";
    static final String SERVER_NAME = "quring-remote-dirs";

    private static final String STATE_PURPOSE = "qrdm";
    // The card waits as long as a confirmation (RelaySettings) plus the round trip.
    private static final long STATE_TTL_SECONDS = 31 * 60;
    private static final int RECENT_SHOWN = 5;
    private static final ObjectMapper CANONICAL = JsonMappers.DEFAULT.copy()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    static final String INSTRUCTIONS = "Remote servers: the machines this conversation works on over ssh — not MCP servers. Attach one the conversation's "
            + "maker may use, with the directory its commands start in, then work there with the sandbox's `ssh <alias>` and `scp`. When the person's request needs work on a server "
            + "(reading its logs or files, checking or changing a service, running a command there) and no remote server "
            + "attached to this conversation fits, call " + EDIT + " with op attach — the maker picks the server and the "
            + "directory on a card in the conversation — instead of asking the person in prose which server to use or telling "
            + "them to attach one. Call " + READ + " first when you need to know what is attached or which servers the maker "
            + "may attach. Only the turns of the person who made this conversation attach, detach or read them.";

    private final SessionRemoteDirs dirs;
    private final SessionStore sessions;
    private final SignedPayloads signed;

    RemoteDirsMcp(SessionRemoteDirs dirs, SessionStore sessions, SignedPayloads signed) {
        this.dirs = dirs;
        this.sessions = sessions;
        this.signed = signed;
    }

    /** The server's own head — {@code server/discover} and {@code initialize} answer it. */
    ObjectNode serverInfo() {
        return JsonMappers.DEFAULT.createObjectNode().put("name", SERVER_NAME).put("title", Words.say("dirs.title")).put("version", "1");
    }

    ArrayNode tools() {
        ArrayNode tools = JsonMappers.DEFAULT.createArrayNode();
        ObjectNode read = tools.addObject().put("name", READ).put("title", Words.say("dirs.titleRead")).put("description",
                "Reads this conversation's remote servers — machines reached over ssh, not MCP servers — and the servers its "
                        + "maker may attach; changes nothing. "
                        + "Returns whether the maker's desktop app is linked (commands on a server run only while it is); "
                        + "each attached server — its alias (what you type: `ssh <alias>`), host, start directory, kind "
                        + "(customer server or internal box) and why it cannot be used now, null when it can; the servers the "
                        + "maker may attach — host, kind, tier, whether usable now and why not, and its default directory; and "
                        + "at most 20 places the maker attached in their conversations, most used first.");
        read.putObject("inputSchema").put("type", "object").putObject("properties");
        read.putObject("annotations").put("readOnlyHint", true);

        ObjectNode edit = tools.addObject().put("name", EDIT).put("title", Words.say("dirs.titleEdit")).put("description",
                "Attaches a server to this conversation, with the directory its commands start in, or detaches one — only after the conversation's maker "
                        + "confirms it on a card in the conversation; nothing changes before that. op attach: the card lets the "
                        + "maker pick the server, among those they may use, and the start directory; your host, dir and alias only "
                        + "prefill it and the maker may change them. On confirm the result gives the alias, host, directory and "
                        + "kind, and `ssh <alias> '<command>'` and `scp` work at once, in this turn too. op detach: the card "
                        + "asks the maker to take the alias off, and commands on it stop. If the maker declines, nothing changes "
                        + "and the result says so: do not ask again for the same thing in this turn unless the person asks; go "
                        + "on without it or tell them what you needed it for. Attaching lends the maker's own account on that "
                        + "server; every command still passes the command rules and may be asked in their desktop app, which need "
                        + "not be linked to attach but must be for commands to run.");
        ObjectNode schema = edit.putObject("inputSchema").put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("op").put("type", "string").putArray("enum").add("attach").add("detach");
        props.putObject("host").put("type", "string").put("description",
                "attach: the server to prefill, a `host` among " + READ + "'s candidates. Leave it out to let the maker choose.");
        props.putObject("dir").put("type", "string").put("maxLength", 1024).put("description",
                "attach: the directory to prefill, an absolute path or one under `~`.");
        props.putObject("alias").put("type", "string").put("pattern", "^[a-z0-9][a-z0-9-]{0,31}$").put("description",
                "attach: the alias to prefill, what you will type after `ssh`. detach: the alias to take off, as " + READ
                        + " lists it.");
        schema.putArray("required").add("op");
        edit.putObject("annotations").put("readOnlyHint", false).put("destructiveHint", false);
        edit.putObject("_meta").put(McpToolSpec.META_ASKS_PERSON, true);
        return tools;
    }

    /**
     * One {@code tools/call}.
     *
     * @param turn    the maker's turn the call is made for, as the turn value says; empty when the request carried none
     * @param params  the call's {@code params} — {@code requestState} and {@code inputResponses} when it answers a form
     * @param canAsk  the client declared form elicitation on a request of the revision that carries it
     * @return a {@code CallToolResult}, or an {@code input_required} result
     */
    ObjectNode call(Optional<PcCallTokens.Turn> turn, JsonNode params, boolean canAsk) {
        String tool = params.path("name").asText("");
        JsonNode args = params.path("arguments").isObject() ? params.path("arguments") : JsonMappers.DEFAULT.createObjectNode();
        if (!READ.equals(tool) && !EDIT.equals(tool)) {
            return refused("There is no tool " + tool + " on this server; its tools are " + READ + " and " + EDIT + ".");
        }
        if (turn.isEmpty()) {
            return refused("Nothing was read or changed: this conversation's remote servers are its maker's, and only a "
                    + "turn of the maker — who must also hold the Permission that lets this server act for their turns — "
                    + "reads or changes them. In another participant's turn, tell them the maker attaches remote servers.");
        }
        PcCallTokens.Turn who = turn.get();
        if (READ.equals(tool)) {
            return read(who);
        }
        String op = args.path("op").asText("");
        if (!"attach".equals(op) && !"detach".equals(op)) {
            return refused("op is attach or detach. Nothing was changed.");
        }
        if (params.hasNonNull("requestState")) {
            return answered(who, tool, op, args, params);
        }
        if (!canAsk) {
            return refused("Nothing was changed: this client cannot put the card to the maker (it does not declare form "
                    + "elicitation).");
        }
        return "attach".equals(op) ? askAttach(who, tool, args) : askDetach(who, tool, args);
    }

    // ===== read =====

    private ObjectNode read(PcCallTokens.Turn who) {
        SessionRemoteDirs.RemoteDirsState state = dirs.state(who.sessionId(), who.person());
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.put("linked", state.linked());
        ArrayNode attached = out.putArray("attached");
        for (SessionRemoteDirs.AttachedDir d : state.dirs()) {
            attached.addObject().put("alias", d.alias()).put("host", d.host()).put("dir", d.dir()).put("kind", kindOf(d.kind()))
                    .put("unusableReason", d.unusableReason());
        }
        ArrayNode candidates = out.putArray("candidates");
        for (SessionRemoteDirs.Candidate c : state.candidates()) {
            ObjectNode one = candidates.addObject().put("host", c.host()).put("kind", kindOf(c.kind())).put("usable", c.usable())
                    .put("reason", c.reason()).put("defaultDir", c.defaultDir());
            if (c.tier() != null) {
                one.put("tier", c.tier());
            }
        }
        ArrayNode recent = out.putArray("recent");
        for (SessionRemoteDirs.RecentDir r : state.recent()) {
            recent.addObject().put("host", r.host()).put("dir", r.dir()).put("uses", r.uses());
        }
        return done(out.toString(), out);
    }

    // ===== attach =====

    private ObjectNode askAttach(PcCallTokens.Turn who, String tool, JsonNode args) {
        SessionRemoteDirs.RemoteDirsState state = dirs.state(who.sessionId(), who.person());
        List<SessionRemoteDirs.Candidate> usable = state.candidates().stream().filter(SessionRemoteDirs.Candidate::usable).toList();
        if (usable.isEmpty()) {
            String why = state.candidates().isEmpty() ? "the maker has no server they may attach"
                    : state.candidates().stream().map(c -> c.host() + ": " + c.reason()).collect(Collectors.joining("; "));
            return refused("Nothing was attached and the maker was not asked: no server can be attached now (" + why + "). "
                    + "Tell the person; a domain manager or box manager decides who may use which server.");
        }
        String askedHost = text(args, "host");
        SessionRemoteDirs.Candidate host = usable.stream().filter(c -> c.host().equals(askedHost)).findFirst()
                .orElse(usable.size() == 1 ? usable.get(0) : null);
        String dir = text(args, "dir");
        if (dir == null && host != null) {
            dir = state.recent().stream().filter(r -> r.host().equals(host.host())).map(SessionRemoteDirs.RecentDir::dir)
                    .findFirst().orElse(host.defaultDir());
        }
        Set<String> taken = state.dirs().stream().map(SessionRemoteDirs.AttachedDir::alias).collect(Collectors.toSet());
        String alias = aliasFor(text(args, "alias"), host == null ? null : host.host(), taken);

        List<String> lines = new ArrayList<>();
        lines.add(Words.say("dirs.askAttach"));
        lines.add(Words.say("dirs.askAttachMeans"));
        lines.add(state.linked() ? Words.say("dirs.askBrowse")
                : Words.say("dirs.askNotLinked"));
        List<String> recent = state.recent().stream().limit(RECENT_SHOWN).map(r -> r.host() + ":" + r.dir()).toList();
        if (!recent.isEmpty()) {
            lines.add(Words.say("dirs.askRecent", "places", String.join(", ", recent)));
        }

        ObjectNode schema = JsonMappers.DEFAULT.createObjectNode().put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        ObjectNode hostField = properties.putObject("host").put("type", "string").put("title", Words.say("dirs.fieldServer"));
        ArrayNode options = hostField.putArray("oneOf");
        for (SessionRemoteDirs.Candidate c : usable) {
            options.addObject().put("const", c.host()).put("title", label(c));
        }
        if (host != null) {
            hostField.put("default", host.host());
        }
        ObjectNode dirField = properties.putObject("dir").put("type", "string").put("title", Words.say("dirs.fieldDir"))
                .put("description", Words.say("dirs.fieldDirHint")).put("maxLength", 1024).put("pattern", "^(/|~$|~/)")
                .put("x-quring-picker", "remote-server");
        if (dir != null) {
            dirField.put("default", dir);
        }
        ObjectNode aliasField = properties.putObject("alias").put("type", "string").put("title", Words.say("dirs.fieldAlias"))
                .put("description", Words.say("dirs.fieldAliasHint")).put("maxLength", 32)
                .put("pattern", "^[a-z0-9][a-z0-9-]{0,31}$");
        if (alias != null) {
            aliasField.put("default", alias);
        }
        schema.putArray("required").add("host").add("dir").add("alias");
        return inputRequired(String.join("\n", lines), schema, who, tool, args);
    }

    private ObjectNode attach(PcCallTokens.Turn who, JsonNode content) {
        String host = content.path("host").asText("");
        String dir = content.path("dir").asText("");
        // The maker may have attached it in the app's picker while the card waited: that is what they
        // confirm, under the alias it was given there.
        SessionRemoteDirs.RemoteDirsState now = dirs.state(who.sessionId(), who.person());
        Optional<SessionRemoteDirs.AttachedDir> already = now.dirs().stream()
                .filter(d -> d.host().equals(host) && d.dir().equals(SessionRemoteDirs.normalizeDir(dir))).findFirst();
        if (already.isPresent()) {
            return attached(already.get(), now.linked());
        }
        String alias = content.path("alias").asText("");
        SessionRemoteDirs.MutationResult result = dirs.add(who.sessionId(), who.person(), alias, host, dir);
        if (!result.ok()) {
            return refused("The maker confirmed, but nothing was attached: " + result.reason() + " Call " + EDIT
                    + " again to ask the maker again.");
        }
        sessions.markListChanged(who.sessionId());
        SessionRemoteDirs.AttachedDir made = result.state().dirs().stream().filter(d -> d.alias().equals(alias.strip()))
                .findFirst().orElseThrow();
        return attached(made, result.state().linked());
    }

    private static ObjectNode attached(SessionRemoteDirs.AttachedDir made, boolean linked) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode().put("alias", made.alias()).put("host", made.host())
                .put("dir", made.dir()).put("kind", kindOf(made.kind())).put("linked", linked);
        StringBuilder text = new StringBuilder("The maker attached remote server `").append(made.alias()).append("` = ")
                .append(made.host()).append(':').append(made.dir()).append(" (").append(kindOf(made.kind())).append("). Use it now: `ssh ")
                .append(made.alias()).append(" '<command>'` runs one command there, starting in that directory, and `scp ")
                .append(made.alias()).append(":<path> <local>` / `scp <local> ").append(made.alias())
                .append(":<path>` move one file inside it.");
        if (made.unusableReason() != null) {
            text.append(" It cannot be used now: ").append(made.unusableReason());
        }
        if (!linked) {
            text.append(" The maker's desktop app is not linked now: commands are refused until it is; tell the maker.");
        }
        return done(text.toString(), out);
    }

    // ===== detach =====

    private ObjectNode askDetach(PcCallTokens.Turn who, String tool, JsonNode args) {
        String alias = text(args, "alias");
        SessionRemoteDirs.RemoteDirsState state = dirs.state(who.sessionId(), who.person());
        Optional<SessionRemoteDirs.AttachedDir> found = state.dirs().stream().filter(d -> d.alias().equals(alias)).findFirst();
        if (found.isEmpty()) {
            String held = state.dirs().stream().map(SessionRemoteDirs.AttachedDir::alias).collect(Collectors.joining(", "));
            return refused("Nothing was detached: this conversation has no remote server `" + alias + "`. "
                    + (held.isEmpty() ? "It has none." : "Its aliases are " + held + "."));
        }
        SessionRemoteDirs.AttachedDir d = found.get();
        ObjectNode schema = JsonMappers.DEFAULT.createObjectNode().put("type", "object");
        ObjectNode choice = schema.putObject("properties").putObject("choice").put("type", "string").put("title", Words.say("dirs.fieldChoice"));
        choice.putArray("enum").add("approve").add("keep");
        choice.put("default", "keep");
        schema.putArray("required").add("choice");
        return inputRequired(Words.say("dirs.askDetach", "alias", d.alias(), "host", d.host(), "dir", d.dir()), schema, who, tool, args);
    }

    private ObjectNode detach(PcCallTokens.Turn who, String alias) {
        SessionRemoteDirs.MutationResult result = dirs.remove(who.sessionId(), who.person(), alias);
        if (!result.ok()) {
            return refused("The maker confirmed, but nothing was detached: " + result.reason());
        }
        sessions.markListChanged(who.sessionId());
        return done("The maker detached remote server `" + alias + "`; `ssh " + alias + "` and `scp` on it are refused now.",
                JsonMappers.DEFAULT.createObjectNode().put("alias", alias).put("detached", true));
    }

    // ===== the maker's answer =====

    private ObjectNode answered(PcCallTokens.Turn who, String tool, String op, JsonNode args, JsonNode params) {
        Optional<JsonNode> state = signed.verify(STATE_PURPOSE, params.path("requestState").asText(""));
        if (state.isEmpty()) {
            return refused("This requestState is not one this server gave, or it has expired. Call " + EDIT
                    + " again to ask the maker again. Nothing was changed.");
        }
        JsonNode s = state.get();
        if (!s.path("u").asText("").equals(who.person()) || !s.path("s").asText("").equals(who.sessionId())
                || !s.path("t").asText("").equals(tool) || !s.path("a").asText("").equals(digest(args))) {
            return refused("This requestState belongs to another call; retry the same tool with the same arguments. "
                    + "Nothing was changed.");
        }
        JsonNode response = params.path("inputResponses").path(INPUT_KEY);
        String action = response.path("action").asText("");
        JsonNode content = response.path("content");
        if (!"accept".equals(action)) {
            return done("attach".equals(op)
                    ? "The maker declined: no remote server was attached. Do not ask again for it in this turn unless the "
                            + "person asks; go on without it, or tell the person what you needed it for."
                    : "The maker kept `" + text(args, "alias") + "` attached.", null);
        }
        if ("attach".equals(op)) {
            return attach(who, content);
        }
        if (!"approve".equals(content.path("choice").asText(""))) {
            return done("The maker kept `" + text(args, "alias") + "` attached.", null);
        }
        return detach(who, text(args, "alias"));
    }

    // ===== shapes =====

    private ObjectNode inputRequired(String message, ObjectNode schema, PcCallTokens.Turn who, String tool, JsonNode args) {
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode().put("resultType", "input_required");
        ObjectNode request = result.putObject("inputRequests").putObject(INPUT_KEY).put("method", "elicitation/create");
        ObjectNode p = request.putObject("params").put("mode", "form").put("message", message);
        p.set("requestedSchema", schema);
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("u", who.person()).put("s", who.sessionId()).put("t", tool)
                .put("a", digest(args));
        result.put("requestState", signed.sign(STATE_PURPOSE, body, STATE_TTL_SECONDS));
        return result;
    }

    static ObjectNode done(String text, JsonNode structured) {
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", text);
        if (structured != null) {
            result.set("structuredContent", structured);
        }
        result.put("isError", false);
        return result;
    }

    static ObjectNode refused(String text) {
        ObjectNode result = done(text, null);
        result.put("isError", true);
        return result;
    }

    private static String label(SessionRemoteDirs.Candidate c) {
        StringBuilder sb = new StringBuilder(c.host()).append(" · ").append("customer".equals(c.kind()) ? Words.say("dirs.kindCustomer") : Words.say("dirs.kindInternal"));
        if (c.tier() != null) {
            sb.append(" · Tier ").append(c.tier());
        }
        return sb.toString();
    }

    private static String kindOf(String kind) {
        return "fleet".equals(kind) ? "internal box" : "customer".equals(kind) ? "customer server" : "unknown";
    }

    // The agent's alias when it is well formed and free, else the host's name, with -2, -3… when taken — as the app's picker
    // names a new pick.
    static String aliasFor(String suggested, String host, Set<String> taken) {
        if (suggested != null && suggested.matches("^[a-z0-9][a-z0-9-]{0,31}$") && !taken.contains(suggested)) {
            return suggested;
        }
        if (host == null) {
            return null;
        }
        String base = host.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]+", "-").replaceAll("^-+", "");
        base = base.isEmpty() ? "remote" : base.substring(0, Math.min(base.length(), 28)).replaceAll("-+$", "");
        if (base.isEmpty()) {
            base = "remote";
        }
        Set<String> used = new LinkedHashSet<>(taken);
        if (!used.contains(base)) {
            return base;
        }
        for (int n = 2; ; n++) {
            String next = base + "-" + n;
            if (!used.contains(next)) {
                return next;
            }
        }
    }

    private static String text(JsonNode args, String field) {
        JsonNode v = args.get(field);
        return v != null && v.isTextual() && !v.asText().isBlank() ? v.asText().strip() : null;
    }

    private static String digest(JsonNode value) {
        try {
            byte[] canonical = CANONICAL.writeValueAsBytes(CANONICAL.treeToValue(value, Object.class));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical), 0, 16);
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
