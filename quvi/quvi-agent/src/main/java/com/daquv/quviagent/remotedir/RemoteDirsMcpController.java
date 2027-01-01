package com.daquv.quviagent.remotedir;

import java.util.Optional;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.pccall.PcCallTokens;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.PersonLanguage;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * The remote servers MCP Server's door — an MCP Server quring ships, registered in quring's registry like any other (the
 * deployment registers it at the address it is reached at inside the deployment). It speaks the stateless revision, in which
 * a server asks the person with {@code input_required}, and answers {@code initialize} for clients and probes of the earlier one.
 *
 * <p>Contract: its protected resource metadata names quring as the authorization server and declares the {@value
 * PcCallTokens#SCOPE} scope, so quring gives each call of the maker's own turn the turn value naming the person and the
 * conversation; that value, checked against the address the deployment says this server is registered at, is the only identity read.
 */
@Slf4j
@RestController
class RemoteDirsMcpController {

    static final String PATH = "/mcp/remote";
    private static final String STATELESS = "2026-07-28";
    private static final String SESSION_REVISION = "2025-06-18";
    private static final String META_VERSION = "io.modelcontextprotocol/protocolVersion";
    private static final String META_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";
    private static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";

    private final RemoteDirsMcp tools;
    private final PcCallTokens turns;
    private final ObjectProvider<IssuerSettings> issuer;
    private final UnaryOperator<String> languageOf;
    // From the deployment, never from the request: another registered server can name its own host in the request it sends here.
    private final String ownAddress;

    @Autowired
    RemoteDirsMcpController(RemoteDirsMcp tools, PcCallTokens turns, ObjectProvider<IssuerSettings> issuer, PersonLanguage languages,
                            RemoteDirSettings settings) {
        this(tools, turns, issuer, languages::of, settings.mcpAddress());
    }

    RemoteDirsMcpController(RemoteDirsMcp tools, PcCallTokens turns, ObjectProvider<IssuerSettings> issuer,
                            UnaryOperator<String> languageOf, String ownAddress) {
        this.ownAddress = ownAddress;
        this.languageOf = languageOf;
        this.tools = tools;
        this.turns = turns;
        this.issuer = issuer;
    }

    /** RFC 9728 — the registry reads it when the server is registered. */
    @GetMapping(path = "/.well-known/oauth-protected-resource" + PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> metadata() {
        IssuerSettings quring = issuer.getIfAvailable();
        if (quring == null) {
            return ResponseEntity.notFound().build();
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("resource", ownAddress)
                .put("resource_name", Words.say("dirs.title"));
        body.putArray("authorization_servers").add(quring.issuer());
        body.putArray("scopes_supported").add(PcCallTokens.SCOPE);
        body.putArray("bearer_methods_supported").add("header");
        return ResponseEntity.ok(body);
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> post(@RequestHeader(value = McpCall.TURN_HEADER, required = false) String turn,
                                  @RequestBody(required = false) JsonNode body) {
        if (body == null || !body.isObject()) {
            return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                    .body(error(null, -32600, "a JSON-RPC request object is required"));
        }
        JsonNode id = body.get("id");
        String method = body.path("method").asText("");
        JsonNode params = body.path("params");
        if (id == null || id.isNull()) {
            // A notification — nothing to answer.
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }
        boolean stateless = STATELESS.equals(params.path("_meta").path(META_VERSION).asText(null));
        ObjectNode result = switch (method) {
            case "initialize" -> head(params.path("protocolVersion").asText(SESSION_REVISION));
            case "server/discover" -> head(STATELESS);
            case "ping" -> JsonMappers.DEFAULT.createObjectNode();
            case "tools/list" -> {
                ObjectNode r = JsonMappers.DEFAULT.createObjectNode();
                r.set("tools", tools.tools());
                yield r;
            }
            case "tools/call" -> {
                Optional<PcCallTokens.Turn> who = turn == null || turn.isBlank() ? Optional.empty()
                        : turns.verifyFor(turn, ownAddress);
                if (who.isEmpty() && turn != null && turns.verify(turn).isPresent()) {
                    log.warn("[remote-servers] a turn value made for another address was refused — this server's address is {}"
                            + " (quvi.agent.remote.mcp-address)", ownAddress);
                }
                boolean canAsk = stateless && params.path("_meta").path(META_CAPABILITIES).path("elicitation").has("form");
                try (Words.Scope spoken = Words.speak(() -> languageOf.apply(who.map(PcCallTokens.Turn::person).orElse(null)))) {
                    yield tools.call(who, params, canAsk);
                }
            }
            default -> null;
        };
        if (result == null) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(error(id, -32601, "method not found: " + method));
        }
        if (stateless) {
            if (!result.has("resultType")) {
                result.put("resultType", "complete");
            }
            result.putObject("_meta").set(META_SERVER_INFO, tools.serverInfo());
        }
        ObjectNode envelope = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0");
        envelope.set("id", id);
        envelope.set("result", result);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(envelope);
    }

    private ObjectNode head(String revision) {
        ObjectNode r = JsonMappers.DEFAULT.createObjectNode().put("protocolVersion", revision);
        r.putObject("capabilities").putObject("tools");
        r.set("serverInfo", tools.serverInfo());
        r.put("instructions", RemoteDirsMcp.INSTRUCTIONS);
        return r;
    }

    private static ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode envelope = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0");
        envelope.set("id", id);
        envelope.putObject("error").put("code", code).put("message", message);
        return envelope;
    }
}
