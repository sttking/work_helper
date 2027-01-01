package com.daquv.quviagent.mcpserver;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.issuer.McpCallers;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.BuiltinTools;
import com.daquv.quviagent.relay.ClientConfirmation;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.session.ClientTools;
import com.daquv.quviagent.settings.Branding;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.PersonLanguage;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * quring's own tools as an MCP Server — what a person may do in a conversation here, done from another quring or MCP client
 * as that person, with their roles here.
 *
 * <p>Invariant: nothing is written on the first call. The card a write needs is sent back as a form to put to the person, and
 * the write runs only on a second call that carries their acceptance, for the same person, client, tool and arguments, once,
 * and only while the card would still say the same ({@link ClientConfirmation}).
 *
 * <p>Contract: the server trusts the client to have put the form to the person, as every MCP server does; a client that does
 * not declare it can ask is refused every write.
 */
@Component
class QuringMcp {

    static final String INPUT_KEY = "confirm";
    static final String SERVER_NAME = "quring";
    static final String INSTRUCTIONS = "Another deployment of this service: its own accounts, settings, triggers, Memory, Skills, apps and logs, "
            + "and its own conversations, not those of the deployment this conversation runs in. Use these tools only when the person names it or "
            + "clearly means it. Every tool acts as the person's own account there, with the roles it has there. A write is "
            + "confirmed by the person on a card here; a secret is typed only on that deployment's own screen, so give the person "
            + "its address when a tool says so.";

    private static final String STATE_PURPOSE = "qqm";
    // A client may keep its card open as long as quring keeps its own (RelaySettings), plus the round trip.
    private static final long STATE_TTL_SECONDS = 31 * 60;
    private static final ObjectMapper CANONICAL = JsonMappers.DEFAULT.copy()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private final ClientTools tools;
    private final McpCallers callers;
    private final SignedPayloads signed;
    private final AuditLog audit;
    private final Branding branding;
    private final PersonLanguage languages;

    QuringMcp(ClientTools tools, McpCallers callers, SignedPayloads signed, AuditLog audit, Branding branding,
             PersonLanguage languages) {
        this.tools = tools;
        this.callers = callers;
        this.signed = signed;
        this.audit = audit;
        this.branding = branding;
        this.languages = languages;
    }

    ObjectNode serverInfo() {
        return JsonMappers.DEFAULT.createObjectNode().put("name", SERVER_NAME).put("title", branding.name()).put("version", "1");
    }

    ArrayNode tools(McpCallers.Caller caller) {
        ArrayNode out = JsonMappers.DEFAULT.createArrayNode();
        for (McpToolSpec spec : toolsOf(caller, null, ClientConfirmation.asking(false)).specs()) {
            ObjectNode tool = out.addObject().put("name", spec.name())
                    .put("description", "On the deployment at " + callers.issuer() + ": " + spec.description());
            tool.set("inputSchema", JsonMappers.DEFAULT.valueToTree(spec.inputSchema()));
            tool.putObject("annotations").put("readOnlyHint", ClientTools.READS.contains(spec.name()));
            tool.putObject("_meta").put(McpToolSpec.META_UNDER_SERVER_NAME, true);
        }
        return out;
    }

    /**
     * One {@code tools/call}.
     *
     * @param params the call's {@code params} — {@code requestState} and {@code inputResponses} when it answers a form
     * @param canAsk the client declared form elicitation on a request of the revision that carries it
     * @param callId the caller's id for the call, null when it sent none
     * @return a {@code CallToolResult}, or an {@code input_required} result
     */
    ObjectNode call(McpCallers.Caller caller, JsonNode params, boolean canAsk, String callId) {
        String tool = params.path("name").asText("");
        Map<String, Object> args = params.path("arguments").isObject() ? JsonMappers.DEFAULT.convertValue(
                params.path("arguments"), new TypeReference<Map<String, Object>>() { }) : Map.of();
        Line line = new Line(caller, tool, callId);
        if (!ClientTools.NAMES.contains(tool)) {
            return refused("There is no tool " + tool + " on this server.");
        }
        line.write(AuditEntry.Action.TOOL_CALL, null, null, args.toString().getBytes(StandardCharsets.UTF_8).length, null);
        if (!params.hasNonNull("requestState")) {
            String asked = params.path("_meta").path(Elicitation.META_UI_LANGUAGE).asText("");
            try (Words.Scope spoken = Words.LANGUAGES.contains(asked) ? Words.speak(asked)
                    : languages.speakTo(caller.account().userId())) {
                return run(caller, tool, args, ClientConfirmation.asking(canAsk), null, line);
            }
        }
        Optional<JsonNode> state = signed.verify(STATE_PURPOSE, params.path("requestState").asText(""));
        if (state.isEmpty()) {
            return refused("This requestState is not one this server gave, or it has expired. Nothing was written. Call the "
                    + "tool again to ask the person again.");
        }
        JsonNode s = state.get();
        if (!s.path("u").asText().equals(caller.account().userId()) || !s.path("c").asText().equals(digest(caller.clientId()))
                || !s.path("t").asText().equals(tool) || !s.path("a").asText().equals(digest(args))) {
            line.write(AuditEntry.Action.CONFIRMATION_DENIED, s.path("j").asText(), "NOT_THIS_CALL", null, null);
            return refused("This requestState belongs to another call. Nothing was written. Retry the same tool with the "
                    + "same arguments.");
        }
        String id = s.path("j").asText();
        long expires = s.path("exp").asLong();
        if (!"accept".equals(params.path("inputResponses").path(INPUT_KEY).path("action").asText(""))) {
            // A refusal ends the card as an approval does: the same state cannot be accepted later.
            callers.claimOnce(id, expires);
            line.write(AuditEntry.Action.CONFIRMATION_REJECTED, id, "OK", null, null);
            return done("The person declined. Nothing was written. Do not ask again unless they ask for it.", false);
        }
        // The card is made again to be compared with the one accepted, so it is made in the language of that one.
        try (Words.Scope spoken = Words.speak(s.path("l").asText())) {
            return run(caller, tool, args, ClientConfirmation.approved(s.path("d").asText(), () -> {
                boolean first = callers.claimOnce(id, expires);
                line.write(first ? AuditEntry.Action.CONFIRMATION_APPROVED : AuditEntry.Action.CONFIRMATION_DENIED, id,
                        first ? "OK" : "USED", null, null);
                return first;
            }), id, line);
        }
    }

    private ObjectNode run(McpCallers.Caller caller, String tool, Map<String, Object> args,
                           ClientConfirmation confirmation, String confirmationId, Line line) {
        BuiltinTools offered = toolsOf(caller, tool, confirmation);
        if (!offered.offers(tool)) {
            line.blocked(confirmationId, ToolResponse.NOT_AUTHORIZED);
            return refused("This person's account at " + callers.issuer() + " is not offered " + tool + ". Nothing was done.");
        }
        String text = offered.call(confirmationId, tool, args);
        if (confirmation.message() != null) {
            return ask(caller, tool, args, confirmation, line);
        }
        if (confirmation.refusal() != null) {
            line.write(AuditEntry.Action.TOOL_RESULT, confirmationId, ToolResponse.PRECONDITION_NOT_MET, null, null);
            return refused(confirmation.refusal() + " Its address is " + callers.issuer());
        }
        boolean failed = ToolResponse.isError(text);
        line.write(AuditEntry.Action.TOOL_RESULT, confirmationId, failed ? ToolResponse.codeOf(text) : "OK", null,
                text.length());
        return done(text, failed);
    }

    private ObjectNode ask(McpCallers.Caller caller, String tool, Map<String, Object> args, ClientConfirmation confirmation,
                           Line line) {
        String id = UUID.randomUUID().toString();
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode().put("resultType", "input_required");
        ObjectNode form = result.putObject("inputRequests").putObject(INPUT_KEY).put("method", "elicitation/create")
                .putObject("params").put("mode", "form").put("message", confirmation.message());
        if (confirmation.card() != null) {
            form.putObject("_meta").set(Elicitation.META_CARD, confirmation.card());
        }
        form.putObject("requestedSchema").put("type", "object").putObject("properties");
        result.put("requestState", signed.sign(STATE_PURPOSE, JsonMappers.DEFAULT.createObjectNode()
                .put("u", caller.account().userId()).put("c", digest(caller.clientId())).put("t", tool).put("a", digest(args))
                .put("d", confirmation.digest()).put("l", Words.language()).put("j", id), STATE_TTL_SECONDS));
        line.asked(id, confirmation.because());
        return result;
    }

    private BuiltinTools toolsOf(McpCallers.Caller caller, String tool, ClientConfirmation confirmation) {
        return tools.of(caller.account(), caller.clientId(), tool, confirmation);
    }

    /** The Audit Log lines of one call — the caller's token and call id join them to the lines the caller keeps. */
    private final class Line {

        private final McpCallers.Caller caller;
        private final String tool;
        private final String callId;

        Line(McpCallers.Caller caller, String tool, String callId) {
            this.caller = caller;
            this.tool = tool;
            this.callId = callId;
        }

        void write(AuditEntry.Action action, String confirmationId, String code, Integer argBytes, Integer resultBytes) {
            audit.record(entry(action, confirmationId, code, argBytes, resultBytes));
        }

        void asked(String confirmationId, AuditEntry.Basis because) {
            audit.record(entry(AuditEntry.Action.CONFIRMATION_REQUESTED, confirmationId, "OK", null, null).because(because));
        }

        // 이 사람의 역할이나 Group 이 그 도구를 닫았다.
        void blocked(String confirmationId, String code) {
            audit.record(entry(AuditEntry.Action.TOOL_RESULT, confirmationId, code, null, null)
                    .blockedBy(AuditEntry.Basis.LIMIT));
        }

        private AuditEntry entry(AuditEntry.Action action, String confirmationId, String code, Integer argBytes,
                                 Integer resultBytes) {
            return new AuditEntry(Instant.now(), null, null, caller.account().userId(), action, tool, confirmationId, code,
                    argBytes, resultBytes, null, caller.tokenId(), callId);
        }
    }

    private static ObjectNode done(String text, boolean failed) {
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", text);
        return result.put("isError", failed);
    }

    private static ObjectNode refused(String text) {
        return done(text, true);
    }

    private static String digest(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(CANONICAL.writeValueAsBytes(value)));
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
