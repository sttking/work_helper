package com.daquv.quviagent.apps;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpKeyRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.CallLines;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 앱이 사람의 권한으로 MCP 도구를 부르는 길 — 앱의 호스트가 manifest 의 선언을 확인한 호출만 여기 온다. 서버는 quring 에
 * 등록된 MCP Server({@link AttachedServers}) 하나다. 호출은 그 사람의 토큰으로 가고(그 사람이 서버에 준 grant 가 없으면 동의 안내로
 * 끝난다), 바꾸는 도구는 부를 때마다 사람에게 묻는다.
 *
 * <p>어느 서버인가: 서버가 스스로 밝힌 {@code serverInfo.name} 으로 가리킨다 — 관리자가 고른 등록 이름이 아니라서, 제품이 싣는 앱이
 * 배포마다 다른 이름에 기대지 않는다. 그런 서버가 없으면 등록 이름으로 가리킨다. {@link DeploymentReads#SERVER} 만은 서버가 아니라 이
 * 배포 자신의 읽기 도구다 — 같은 이름을 밝히는 서버가 있어도 그쪽으로 가지 않는다.
 *
 * <p>누가 묻는가: 스스로 묻는다고 등록된 서버({@link McpServer#asksBeforeWrites})는 서버가 묻고(그 물음이 곧 확인이다 — 위에 한 번
 * 더 묻지 않는다), 그 밖의 서버는 도구가 {@code readOnlyHint} 로 읽기만 한다고 밝히지 않은 한 quring 이 부르기 전에 묻는다 — 서버가 쓰기마다
 * 묻는지 quring 은 알 수 없으므로 등록이 밝히지 않았으면 묻는다.
 *
 * <p>함정: 확인 표는 그 사람·앱·서버(이름과 주소)·도구·인자에 묶이고 한 번만 받는다. 표를 두 번 받게 하면 한 번의 허락이 다음 호출의 근거가 된다.
 * 받은 표는 모든 인스턴스가 보는 곳({@link AppConfirmationUses})에 적는다 — 한 인스턴스의 메모리면 이중화에서 인스턴스마다 한 번씩 돈다.
 */
public final class AppToolCalls {

    static final String PURPOSE = "app-tool-call";
    static final long CONFIRMATION_SECONDS = 600;
    private static final String HOST = "host";
    private static final String SERVER = "server";
    private static final ObjectMapper CANONICAL =
            JsonMappers.DEFAULT.copy().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    /** 이 호출이 가는 서버 하나. */
    private record Server(URI address, List<URI> listed, String audience, boolean asksItself) {

        static Server of(McpServer server) {
            return new Server(server.url(), server.listed(), server.audience(), server.asksBeforeWrites());
        }
    }

    /** 사람의 결정. */
    public enum Decision { APPROVE, REJECT }

    /** 한 호출의 끝. */
    public sealed interface Outcome {

        record Done(String text, JsonNode structured) implements Outcome {
        }

        record Refused(String text) implements Outcome {
        }

        /**
         * @param asker {@code server} 면 {@code summary} 는 서버의 물음, {@code quring} 이면 quring 이 선언한 글
         * @param expiresIn 답을 받는 남은 시간(초)
         */
        record Confirm(String confirmation, List<String> summary, String asker, long expiresIn) implements Outcome {
        }

        record Rejected() implements Outcome {
        }

        record ActionRequired(String message) implements Outcome {
        }

        /** 이 배포에 그 이름을 밝히는 서버도 그 이름의 등록된 서버도 없거나, 그 서버를 사람 자신의 것으로 부르지 않거나, 그 사람의 앱에 닫혔거나, 서버에 그 도구가 없다. */
        record NotFound(String message) implements Outcome {
        }

        /** 확인 표가 틀렸거나 이미 쓰였다 — 아무것도 부르지 않았다. */
        record ConfirmationInvalid() implements Outcome {
        }

        /** 이 호출의 확인 표인데 답이 시한을 지나 왔다 — 승인도 거절도 아니고, 아무것도 부르지 않았다. */
        record ConfirmationExpired() implements Outcome {
        }

        record AccountUnavailable() implements Outcome {
        }

        record Unreachable(String reason) implements Outcome {
        }
    }

    private final Relay relay;
    private final PersonRuns runs;
    private final PersonMcpTokens mcpTokens;
    private final SignedPayloads signer;
    private final AttachedServers servers;
    private final Function<String, Set<String>> closed;
    private final AppConfirmationUses uses;
    private final DeploymentReads own;

    /** @param closed 사람 → 그 사람의 앱에 닫힌 서버의 등록 이름. 부를 때마다 읽는다 */
    public AppToolCalls(Relay relay, PersonRuns runs, PersonMcpTokens mcpTokens, SignedPayloads signer,
                        AttachedServers servers, Function<String, Set<String>> closed, AppConfirmationUses uses,
                        DeploymentReads own) {
        this.relay = relay;
        this.runs = runs;
        this.mcpTokens = mcpTokens;
        this.signer = signer;
        // 이름을 묻는 호출부터 거른다 — 공용 인증 정보로는 서버의 이름도 묻지 않는다.
        this.servers = servers.calledAsPerson();
        this.closed = closed;
        this.uses = uses;
        this.own = own;
    }

    /** 사람이 아직 답하지 않은 첫 호출. */
    public Outcome call(String person, String app, String serverName, String tool, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        if (!runs.isUsable(person)) {
            return new Outcome.AccountUnavailable();
        }
        if (DeploymentReads.SERVER.equals(serverName)) {
            if (!own.offers(tool)) {
                return new Outcome.NotFound("This deployment has no tool " + tool + " an app can call.");
            }
            DeploymentReads.Answer answer = own.read(person, null, app, tool, args);
            return answer.data() == null ? new Outcome.Refused(answer.text()) : new Outcome.Done(answer.text(), answer.data());
        }
        Server server;
        try {
            server = server(person, serverName);
        } catch (McpConsentRequired | McpKeyRequired e) {
            return new Outcome.ActionRequired(e.getMessage());
        }
        if (server == null) {
            return new Outcome.NotFound(notFound(serverName));
        }
        ToolGate gate = gateFor(person, app, server);
        try {
            if (!server.asksItself()) {
                Optional<McpToolSpec> spec;
                try {
                    var listed = gate.listAllTools();
                    spec = listed.stream().filter(t -> t.name().equals(tool)).findFirst()
                            .or(() -> listed.stream().filter(t -> t.name().equalsIgnoreCase(tool)).findFirst());
                } catch (ToolGate.ListUnavailable e) {
                    return e.getCause() instanceof McpKeyRequired ? new Outcome.ActionRequired(e.getMessage())
                            : new Outcome.Unreachable(e.getMessage());
                } catch (McpConsentRequired e) {
                    return new Outcome.ActionRequired(e.getMessage());
                }
                if (spec.isEmpty()) {
                    return new Outcome.NotFound("The server " + serverName + " has no tool " + tool + ".");
                }
                if (!spec.get().declaredReadOnly()) {
                    List<String> summary = new ArrayList<>(CallLines.of(serverName, tool, args));
                    summary.addAll(CallLines.files(spec.get().inputSchema(), args));
                    return confirm(gate, person, app, serverName, server, tool, args, HOST, summary, null, null, null,
                            McpCall.newId());
                }
            }
            return outcome(gate, person, app, serverName, server, tool, args, gate.callForApp(tool, args, null));
        } finally {
            gate.close();
        }
    }

    /** 앞서 {@link Outcome.Confirm} 으로 멈춘 호출에 사람이 답했다. */
    public Outcome answer(String person, String app, String serverName, String tool, Map<String, Object> arguments,
                          String confirmation, Decision decision) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        boolean inTime = signer.verify(PURPOSE, confirmation).isPresent();
        Optional<JsonNode> signed = signer.signedBody(PURPOSE, confirmation);
        Server server;
        try {
            server = signed.isEmpty() ? null : server(person, serverName);
        } catch (McpConsentRequired | McpKeyRequired e) {
            return new Outcome.ActionRequired(e.getMessage());
        }
        if (server == null || !boundTo(signed.get(), person, app, serverName, server, tool, args)
                || !useOnce(signed.get())) {
            return new Outcome.ConfirmationInvalid();
        }
        JsonNode ticket = signed.get();
        String id = ticket.path("j").asText();
        String callId = ticket.path("c").asText(null);
        boolean asked = SERVER.equals(ticket.path("k").asText());
        if (!runs.isUsable(person)) {
            return new Outcome.AccountUnavailable();
        }
        ToolGate gate = gateFor(person, app, server);
        try {
            if (!inTime) {
                gate.auditAppConfirmation(AuditEntry.Action.CONFIRMATION_EXPIRED, tool, id, callId);
                return new Outcome.ConfirmationExpired();
            }
            if (decision != Decision.APPROVE) {
                gate.auditAppConfirmation(AuditEntry.Action.CONFIRMATION_REJECTED, tool, id, callId);
                if (asked) {
                    gate.declineForApp(tool, args, ticket.path("ik").asText(), ticket.path("rs").asText(), callId);
                }
                return new Outcome.Rejected();
            }
            gate.auditAppConfirmation(AuditEntry.Action.CONFIRMATION_APPROVED, tool, id, callId);
            if (asked) {
                @SuppressWarnings("unchecked")
                Map<String, Object> approve = JsonMappers.DEFAULT.convertValue(ticket.path("ap"), Map.class);
                return outcome(gate, person, app, serverName, server, tool, args, gate.answerForApp(tool, args,
                        ticket.path("ik").asText(), ticket.path("rs").asText(), approve == null ? Map.of() : approve,
                        callId));
            }
            ToolGate.AppCall call = gate.callForApp(tool, args, callId);
            if (call instanceof ToolGate.AppCall.Ask ask) {
                // 사람은 이 호출을 이미 허락했다 — 서버가 따로 묻는다면 그 물음은 서버의 것이라 그대로 사람에게 간다.
                return confirm(gate, person, app, serverName, server, tool, args, SERVER, ask.summary(),
                        ask.inputKey(), ask.requestState(), ask.approve(), ask.callId());
            }
            return outcome(gate, person, app, serverName, server, tool, args, call);
        } finally {
            gate.close();
        }
    }

    // 어느 서버든 화면을 띄운 그 사람의 토큰으로 간다 — 대화의 턴이 부르는 것과 같은 client 의 호출이다.
    private ToolGate gateFor(String person, String app, Server server) {
        return relay.forApp(person, app, server.listed(), mcpTokens.supplier(person, server.address()));
    }

    private Outcome outcome(ToolGate gate, String person, String app, String serverName, Server server, String tool,
                            Map<String, Object> args, ToolGate.AppCall call) {
        if (call instanceof ToolGate.AppCall.Done done) {
            return new Outcome.Done(done.text(), done.structured());
        }
        if (call instanceof ToolGate.AppCall.Refused refused) {
            return new Outcome.Refused(refused.text());
        }
        if (call instanceof ToolGate.AppCall.ActionRequired action) {
            return new Outcome.ActionRequired(action.message());
        }
        if (call instanceof ToolGate.AppCall.Ask ask) {
            return confirm(gate, person, app, serverName, server, tool, args, SERVER, ask.summary(), ask.inputKey(),
                    ask.requestState(), ask.approve(), ask.callId());
        }
        ToolGate.AppCall.Unreachable unreachable = (ToolGate.AppCall.Unreachable) call;
        return unreachable.toolAbsent() ? new Outcome.NotFound("The server " + serverName + " has no tool " + tool + ".")
                : new Outcome.Unreachable(unreachable.reason());
    }

    private Outcome confirm(ToolGate gate, String person, String app, String serverName, Server server, String tool,
                            Map<String, Object> args, String kind, List<String> summary, String inputKey,
                            String requestState, Map<String, Object> approve, String callId) {
        String id = UUID.randomUUID().toString();
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("j", id).put("p", person).put("a", app).put("s", serverName).put("u", server.address().toString())
                .put("t", tool).put("h", digest(args)).put("k", kind).put("c", callId);
        if (SERVER.equals(kind)) {
            body.put("ik", inputKey).put("rs", requestState);
            body.set("ap", JsonMappers.DEFAULT.valueToTree(approve));
        }
        gate.auditAppConfirmation(AuditEntry.Action.CONFIRMATION_REQUESTED, tool, id, callId);
        return new Outcome.Confirm(signer.sign(PURPOSE, body, CONFIRMATION_SECONDS), summary,
                SERVER.equals(kind) ? "server" : "quring", CONFIRMATION_SECONDS);
    }

    // 이름만이 아니라 주소까지 — 뺐다가 다른 주소로 다시 등록한 같은 이름은 사람이 허락한 서버가 아니다.
    private static boolean boundTo(JsonNode ticket, String person, String app, String serverName, Server server,
                                   String tool, Map<String, Object> args) {
        return person.equals(ticket.path("p").asText(null)) && app.equals(ticket.path("a").asText(null))
                && serverName.equals(ticket.path("s").asText(null))
                && server.address().toString().equals(ticket.path("u").asText(null))
                && tool.equals(ticket.path("t").asText(null)) && digest(args).equals(ticket.path("h").asText(null));
    }

    // 서버가 스스로 밝힌 이름이 먼저고, 그런 서버가 없으면 등록 이름이다. 서버가 밝힌 이름을 아직 모르면 그 서버에 그 사람이 준 grant 로
    // 묻는다 — 다른 서버의 grant 를 보내지 않는다.
    // @throws McpConsentRequired 이름이 맞는 서버가 없는데, 이름을 아직 모르는 서버에 그 사람의 동의가 없어 물어볼 수 없었다
    // @throws McpKeyRequired 위와 같은데, 없는 것이 그 사람의 키다
    private Server server(String person, String name) {
        Set<String> off = closed.apply(person);
        // 닫힌 서버에는 이름도 묻지 않는다 — 등록되지 않은 서버와 같다.
        AttachedServers met = off.isEmpty() ? servers : servers.only(s -> !off.contains(s));
        RuntimeException pending = null;
        try {
            Optional<McpServer> named = met.namedByItself(name, s -> mcpTokens.supplier(person, s.url()));
            if (named.isPresent()) {
                return Server.of(named.get());
            }
        } catch (McpConsentRequired | McpKeyRequired e) {
            pending = e;
        }
        Server found = met.registeredAs(name).map(Server::of).orElse(null);
        if (found == null && pending != null) {
            throw pending;
        }
        return found;
    }

    private static String notFound(String serverName) {
        return "No MCP server an app can call on this deployment is named " + serverName + ".";
    }

    // 만료는 answer 가 따로 가른다 — exp 는 쓴 표를 언제까지 기억할지만 정한다.
    private boolean useOnce(JsonNode ticket) {
        return uses.claim(ticket.path("j").asText(""), Instant.ofEpochSecond(ticket.path("exp").asLong()));
    }

    private static String digest(Map<String, Object> args) {
        try {
            byte[] canonical = CANONICAL.writeValueAsString(args).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
