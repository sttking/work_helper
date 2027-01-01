package com.daquv.quviagent.trigger;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 트리거의 주인으로 등록된 MCP Server 하나를 읽고 구독한다 — 주인이 대화에서 부르는 것과 같은 grant, 같은 게이트(감사·Group 이 도구에
 * 건 것)를 지난다. 서버가 되묻는 호출은 물을 사람이 없어 실패다.
 */
final class SourceServers {

    /** 읽거나 구독하지 못했다 — 글은 주인이 읽는 까닭이다. */
    static final class Unreadable extends RuntimeException {

        Unreadable(String message) {
            super(message, null, false, false);
        }
    }

    private final Relay relay;
    private final PersonRuns runs;
    private final PersonMcpTokens tokens;
    private final AttachedServers servers;
    private final BiFunction<String, Long, ToolRules> toolRules;

    SourceServers(Relay relay, PersonRuns runs, PersonMcpTokens tokens, AttachedServers servers,
                  BiFunction<String, Long, ToolRules> toolRules) {
        this.relay = relay;
        this.runs = runs;
        this.tokens = tokens;
        this.servers = servers;
        this.toolRules = toolRules;
    }

    List<McpToolSpec> tools(String owner, String server) {
        return with(owner, server, ToolGate::listAllTools);
    }

    boolean offersSubscription(String owner, String server) {
        return with(owner, server, ToolGate::offersSubscription);
    }

    /** @return 서버가 구독을 내놓지 않으면 null */
    McpClient.Subscription subscribe(String owner, String server, String resource, McpClient.Updates updates) {
        return with(owner, server, gate -> gate.offersSubscription() ? gate.subscribe(resource, updates) : null);
    }

    JsonNode resource(String owner, String server, String uri) {
        return json(new String(with(owner, server, gate -> gate.readResource(uri)).bytes(), StandardCharsets.UTF_8),
                "the resource " + uri);
    }

    /** @param cursor 커서 인자에 실을 값. 처음이면 null */
    JsonNode call(String owner, Long universeId, McpSettings settings, JsonNode cursor) {
        String tool = settings.tool();
        ToolRules rules = toolRules.apply(owner, universeId);
        if (rules.turnsOff(tool)) {
            throw new Unreadable("a Group you are in turned the tool " + tool + " off for you");
        }
        if (rules.asksFirst(tool)) {
            throw new Unreadable("a Group you are in asks you before each call of " + tool
                    + ", and a trigger's read has no one to ask");
        }
        ObjectNode arguments = settings.arguments() == null ? JsonMappers.DEFAULT.createObjectNode()
                : (ObjectNode) json(settings.arguments(), "the stored arguments");
        if (settings.cursorArgument() != null && cursor != null) {
            arguments.set(settings.cursorArgument(), cursor);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = JsonMappers.DEFAULT.convertValue(arguments, Map.class);
        ToolGate.Read read = with(owner, settings.server(), gate -> gate.read(null, tool, sent));
        if (read instanceof ToolGate.Read.Done done) {
            return done.structured() != null ? done.structured() : json(done.text(), "the tool " + tool);
        }
        if (read instanceof ToolGate.Read.Refused refused) {
            throw new Unreadable("the tool " + tool + " refused: " + refused.text());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            throw new Unreadable(action.message());
        }
        throw new Unreadable(read instanceof ToolGate.Read.Unreachable gone && gone.toolAbsent()
                ? "the server has no tool " + tool : "the server did not answer: "
                + (read instanceof ToolGate.Read.Unreachable away ? away.reason() : "it asked a question"));
    }

    private <T> T with(String owner, String name, Function<ToolGate, T> work) {
        McpServer server = servers.only(toolRules.apply(owner, null)::meets).registeredAs(name)
                .orElseThrow(() -> new Unreadable("no MCP Server is registered as " + name));
        if (!runs.isUsable(owner)) {
            throw new Unreadable("the owner's account is not usable");
        }
        ToolGate gate = relay.reader(owner, null, server.listed(), tokens.supplier(owner, server.url()));
        try {
            return work.apply(gate);
        } catch (McpClientException | ToolGate.ListUnavailable | IllegalStateException e) {
            // 동의가 없으면 이 글에 동의를 시작할 주소가 있다.
            throw new Unreadable(e.getMessage());
        } finally {
            gate.close();
        }
    }

    private static JsonNode json(String text, String what) {
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(text);
            if (node != null && node.isContainerNode()) {
                return node;
            }
        } catch (JsonProcessingException e) {
            // 아래의 까닭으로 — 본문은 서버의 것이라 싣지 않는다.
        }
        throw new Unreadable(what + " did not return a JSON object or array");
    }
}
