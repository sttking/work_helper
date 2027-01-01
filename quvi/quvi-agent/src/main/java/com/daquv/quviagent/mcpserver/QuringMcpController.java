package com.daquv.quviagent.mcpserver;

import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.issuer.McpCallers;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.settings.Branding;
import com.daquv.quviagent.settings.McpServerSetting;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The door of {@link QuringMcp}, at quring's public address. Its protected resource metadata names quring itself as the
 * authorization server, so whoever connects it signs in here. It speaks the stateless revision, in which a server asks the
 * person, and answers {@code initialize} for clients and probes of the earlier one — those can read and not write.
 *
 * <p>Contract: no request is answered without a token of this address, and closed by its setting it answers 404 as if it
 * were not there.
 */
@RestController
class QuringMcpController {

    static final String PATH = IssuerSettings.MCP_PATH;
    static final String METADATA = "/.well-known/oauth-protected-resource" + PATH;
    private static final String STATELESS = "2026-07-28";
    private static final String SESSION_REVISION = "2025-06-18";
    private static final String META_VERSION = "io.modelcontextprotocol/protocolVersion";
    private static final String META_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";
    private static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";

    private final QuringMcp quring;
    private final McpCallers callers;
    private final McpServerSetting setting;
    private final Branding branding;

    QuringMcpController(QuringMcp quring, McpCallers callers, McpServerSetting setting, Branding branding) {
        this.quring = quring;
        this.callers = callers;
        this.setting = setting;
        this.branding = branding;
    }

    @GetMapping(METADATA)
    ResponseEntity<JsonNode> metadata() {
        if (!setting.open()) {
            return ResponseEntity.notFound().build();
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("resource", callers.address())
                .put("resource_name", branding.name());
        body.putArray("authorization_servers").add(callers.issuer());
        body.putArray("bearer_methods_supported").add("header");
        return ResponseEntity.ok(body);
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> post(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                  @RequestHeader(value = McpCall.REQUEST_ID_HEADER, required = false) String callId,
                                  @RequestBody(required = false) JsonNode body) {
        if (!setting.open()) {
            return ResponseEntity.notFound().build();
        }
        Optional<McpCallers.Caller> caller = callers.verify(authorization);
        if (caller.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer resource_metadata=\"" + callers.issuer() + METADATA + "\"").build();
        }
        if (body == null || !body.isObject()) {
            return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                    .body(error(null, -32600, "a JSON-RPC request object is required"));
        }
        JsonNode id = body.get("id");
        if (id == null || id.isNull()) {
            // A notification — nothing to answer.
            return ResponseEntity.accepted().build();
        }
        String method = body.path("method").asText("");
        JsonNode params = body.path("params");
        boolean stateless = STATELESS.equals(params.path("_meta").path(META_VERSION).asText(null));
        ObjectNode result = switch (method) {
            case "initialize" -> head(SESSION_REVISION);
            case "server/discover" -> head(STATELESS);
            case "ping" -> JsonMappers.DEFAULT.createObjectNode();
            case "tools/list" -> {
                ObjectNode r = JsonMappers.DEFAULT.createObjectNode();
                r.set("tools", quring.tools(caller.get()));
                yield r;
            }
            case "tools/call" -> quring.call(caller.get(), params,
                    stateless && params.path("_meta").path(META_CAPABILITIES).path("elicitation").has("form"), callId);
            default -> null;
        };
        if (result == null) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                    .body(error(id, -32601, "method not found: " + method));
        }
        if (stateless) {
            if (!result.has("resultType")) {
                result.put("resultType", "complete");
            }
            result.putObject("_meta").set(META_SERVER_INFO, quring.serverInfo());
        }
        ObjectNode envelope = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0");
        envelope.set("id", id);
        envelope.set("result", result);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(envelope);
    }

    private ObjectNode head(String revision) {
        ObjectNode r = JsonMappers.DEFAULT.createObjectNode().put("protocolVersion", revision);
        r.putObject("capabilities").putObject("tools");
        r.set("serverInfo", quring.serverInfo());
        r.put("instructions", QuringMcp.INSTRUCTIONS);
        return r;
    }

    private static ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode envelope = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0");
        envelope.set("id", id);
        envelope.putObject("error").put("code", code).put("message", message);
        return envelope;
    }
}
