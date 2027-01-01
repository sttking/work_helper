package com.daquv.quviagent.toolscreen;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.apps.DraftScan;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 사람이 Tool Screen 을 붙이고 고치고 지우고 되돌리는 일 — 배포 전체의 것이라 MCP Server 를 등록하는 권한으로만 한다.
 *
 * <p>불변식: 붙는 HTML 은 스스로 완결된다 — 바깥 자원을 부르지 않고 도구를 부르지 않는다. 여기서 거절하는 것은 만드는 쪽에 고칠 단서를 주는
 * 것이고, 막는 쪽은 화면의 샌드박스(CSP)와 도구를 받지 않는 호스트다.
 */
@Service
public class ToolScreens {

    public static final int HTML_MAX_BYTES = 1024 * 1024;
    /** 미리 볼 결과 파일 — 결과의 상한에 인자와 들여쓰기가 더해진다. */
    public static final int SAMPLE_MAX_BYTES = 4 * 1024 * 1024;
    static final int REASON_MAX = 500;
    private static final int REFERENCES_SHOWN = 5;
    private static final int CANDIDATES = 50;
    private static final int DESCRIPTION_SHOWN = 160;
    private static final String NOT_A_SAMPLE = "'preview' is a result file of this tool as SaveToolResult saves it: a JSON "
            + "object with a content array and, when the tool gives one, structuredContent";
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    // 문서 선언이나 태그로 시작하는 글 — 앞의 주석은 건너뛴다. XML·SVG 는 HTML 이 아니다.
    private static final Pattern HTML = Pattern.compile("\\A\\s*(?:<!--.*?-->\\s*)*<(?:!doctype\\s+html|(?!svg\\b)[a-z])",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TOOL_CALL = Pattern.compile("tools/call");

    /** 받지 않는다 — 무엇을 고칠지 말하는 영어 문장이다. */
    public static final class Refused extends RuntimeException {
        private final boolean forbidden;

        private Refused(boolean forbidden, String message) {
            super(message, null, false, false);
            this.forbidden = forbidden;
        }

        public boolean forbidden() {
            return forbidden;
        }
    }

    /**
     * 목록의 한 줄.
     *
     * @param state      ok | check(붙인 뒤 도구의 {@code outputSchema} 가 바뀌었거나 그 도구가 없다) | failed(그리지 못했다) | unknown(지금
     *                   서버의 도구를 읽지 못했다) | removed(지웠고 되돌릴 수 있다)
     * @param changedAt  ISO-8601
     * @param failedAt   마지막으로 그리지 못한 때. 없으면 null
     */
    public record Listed(String id, String server, String tool, String state, long version, String changedBy,
                         String changedAt, String reason, String failedAt) {
    }

    /** @param change set | delete | restore. @param restorable HTML 이 있어 되돌릴 수 있다 */
    public record Version(long version, String change, String changedBy, String changedAt, String reason,
                          boolean restorable) {
    }

    /** @param html 지금 그리는 HTML. 지웠으면 null. @param versions 최근 것이 앞 */
    public record Detail(String id, String server, String tool, String html, List<Version> versions) {
    }

    /** 붙여도 되는 HTML. @param replaces 이미 붙은 것을 고치는가. @param declared 그 도구가 서버가 낸 화면을 밝혔는가 */
    public record Checked(String server, String tool, String html, boolean replaces, boolean declared,
                          String outputSchema) {
    }

    /** 미리 볼 결과 — {@code SaveToolResult} 가 둔 파일의 내용이다. */
    public record Sample(JsonNode input, JsonNode content, JsonNode structuredContent) {

        /** 결과에 있던 글자 값 가운데 HTML 에 그대로 든 것 — 앞의 몇 개. */
        public List<String> copiedInto(String html) {
            return SampleValues.copiedInto(html, content, structuredContent);
        }
    }

    /** 새로 등록한 서버에서 화면을 만들지 물어볼 만한 도구. */
    public record Candidate(String tool, String description) {
    }

    private final ToolScreenStore store;
    private final ToolResultStore results;
    private final McpServers servers;
    private final PersonMcpTokens tokens;
    private final Permissions permissions;
    private final AuditLog audit;

    ToolScreens(ToolScreenStore store, ToolResultStore results, McpServers servers, PersonMcpTokens tokens, Permissions permissions,
                AuditLog audit) {
        this.store = store;
        this.results = results;
        this.servers = servers;
        this.tokens = tokens;
        this.permissions = permissions;
        this.audit = audit;
    }

    public static String id(String server, String tool) {
        return server + "/" + tool;
    }

    /** 읽기만 하고 감사에 남기지 않는다. */
    public boolean mayEdit(String person) {
        return permissions.holds(person, McpServerPermissions.MCP_SERVER_REGISTER);
    }

    public List<Listed> list(String person) {
        holder(person);
        // 서버마다 한 번만 읽는다. 읽지 못한 서버는 null 로 남는다.
        Map<String, Map<String, McpToolSpec>> offered = new HashMap<>();
        Map<String, McpServer> registered = new HashMap<>();
        servers.attachable().forEach(s -> registered.put(s.name(), s));
        return store.rows().stream().map(row -> {
            ToolScreenStore.Change last = store.changes(row.screenId()).get(0);
            String state;
            if (row.drawn() == null) {
                state = "removed";
            } else if (row.failedAt() != null) {
                state = "failed";
            } else {
                Map<String, McpToolSpec> tools = offered.computeIfAbsent(row.server(),
                        name -> toolsOrEmpty(person, registered.get(name)));
                McpToolSpec spec = tools.get(row.tool());
                state = tools.isEmpty() ? "unknown" : spec != null
                        && sameSchema(store.outputSchema(row.screenId(), row.drawn()), schemaOf(spec)) ? "ok" : "check";
            }
            return new Listed(id(row.server(), row.tool()), row.server(), row.tool(), state, row.version(), last.by(),
                    iso(last.changedAt()), last.reason(), iso(row.failedAt()));
        }).toList();
    }

    public Detail detail(String person, String server, String tool) {
        holder(person);
        ToolScreenStore.Row row = row(server, tool);
        return new Detail(id(server, tool), server, tool,
                row.drawn() == null ? null : store.html(row.screenId(), row.drawn()),
                store.changes(row.screenId()).stream().map(c -> new Version(c.version(), c.kind(), c.by(),
                        iso(c.changedAt()), c.reason(), c.hasHtml())).toList());
    }

    /**
     * 붙여도 되는지 본다. 아무것도 쓰지 않는다.
     *
     * @param route PC 를 거쳐야 닿는 서버로 가는 이 대화의 길. 없으면 null
     */
    public Checked check(String person, String server, String tool, byte[] file, PcRoute route) {
        holder(person);
        String html = html(file);
        McpServer registered = servers.attachable().stream().filter(s -> s.name().equals(server)).findFirst()
                .orElseThrow(() -> refused("No MCP Server is registered as '" + server + "'"));
        Map<String, McpToolSpec> tools;
        try {
            tools = tools(person, registered, route);
        } catch (McpClientException e) {
            throw refused("The tools of '" + server + "' could not be read, so the tool cannot be checked: "
                    + e.getMessage());
        }
        McpToolSpec spec = tools.get(tool);
        if (spec == null) {
            throw refused("'" + server + "' has no tool named '" + tool + "'. Use the name the server gives it: "
                    + String.join(", ", tools.keySet().stream().sorted().limit(50).toList()));
        }
        return new Checked(server, tool, html, store.attached(server, tool).isPresent(), spec.uiResourceUri() != null
                && !spec.uiResourceUri().isBlank(), schemaOf(spec));
    }

    /** 미리 볼 결과 파일을 읽는다. */
    public static Sample sample(String server, String tool, byte[] file) {
        JsonNode read;
        try {
            read = MAPPER.readTree(file);
        } catch (IOException e) {
            throw refused(NOT_A_SAMPLE);
        }
        if (read == null || !read.path("content").isArray()) {
            throw refused(NOT_A_SAMPLE);
        }
        if (!server.equals(read.path("server").asText(server)) || !tool.equals(read.path("tool").asText(tool))) {
            throw refused("The preview is a result of '" + id(read.path("server").asText(), read.path("tool").asText())
                    + "', not of '" + id(server, tool) + "'");
        }
        JsonNode structured = read.hasNonNull("structuredContent") ? read.get("structuredContent") : null;
        if (ToolResultStore.tooLarge(ToolResultStore.drawable(read.get("content"), structured))) {
            throw refused("The result in the preview is over 1 MB, and no Tool Screen draws such a result");
        }
        return new Sample(read.path("input").isObject() ? read.get("input") : MAPPER.createObjectNode(),
                read.get("content"), structured);
    }

    /** 확인 카드가 기다리는 동안 그 사람의 화면이 그릴 것을 둔다. */
    public boolean keepPreview(String sessionId, String workflowId, String callId, String person, Checked checked,
                               Sample sample) {
        return results.keepPreview(new ToolResultStore.Call(sessionId, workflowId, callId, person, checked.server(),
                checked.tool()), sample.input(), sample.content(), sample.structuredContent(), checked.html());
    }

    public void dropPreview(String workflowId, String callId) {
        results.drop(workflowId, callId);
    }

    /**
     * 화면이 없고 조회만 한다고 밝힌 도구.
     *
     * @return 그 서버의 도구를 아직 읽지 못하면(동의하지 않은 서버) null
     */
    public List<Candidate> candidates(String person, String server, PcRoute route) {
        // 등록은 이미 끝났다 — 읽지 못한 것이 그 답을 실패로 바꾸지 않는다.
        try {
            McpServer registered = servers.attachable().stream().filter(s -> s.name().equals(server)).findFirst()
                    .orElse(null);
            if (registered == null) {
                return null;
            }
            return tools(person, registered, route).values().stream()
                    .filter(t -> t.visibleToModel() && t.declaredReadOnly())
                    .filter(t -> t.uiResourceUri() == null || t.uiResourceUri().isBlank())
                    .sorted(Comparator.comparing(McpToolSpec::name)).limit(CANDIDATES)
                    .map(t -> new Candidate(t.name(), firstLine(t.description()))).toList();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String firstLine(String description) {
        String line = description == null ? "" : description.strip().lines().findFirst().orElse("");
        return line.length() <= DESCRIPTION_SHOWN ? line : line.substring(0, DESCRIPTION_SHOWN);
    }

    /** @return 새 번호 */
    public long attach(String person, Checked checked, String reason) {
        holder(person);
        // 카드를 기다리는 사이에 빠진 서버의 것은 남기지 않는다.
        if (servers.attachable().stream().noneMatch(s -> s.name().equals(checked.server()))) {
            throw refused("No MCP Server is registered as '" + checked.server() + "'");
        }
        long version = store.set(checked.server(), checked.tool(), checked.html(), checked.outputSchema(), person,
                reason(reason));
        record(person, checked.server(), checked.tool(), checked.replaces() ? "edit" : "attach");
        return version;
    }

    public void remove(String person, String server, String tool, String reason) {
        holder(person);
        if (!store.delete(server, tool, person, reason(reason))) {
            throw refused("No Tool Screen is attached to '" + id(server, tool) + "'");
        }
        record(person, server, tool, "remove");
    }

    /** @return 새 번호 — 되돌린 것도 새 변경이다 */
    public long restore(String person, String server, String tool, long version, String reason) {
        holder(person);
        long made = store.restore(server, tool, version, person, reason(reason))
                .orElseThrow(() -> refused("'" + id(server, tool) + "' has no version " + version + " to restore"));
        record(person, server, tool, "restore");
        return made;
    }

    /** 한 줄로 쓴 이유. */
    public static String reason(String raw) {
        String reason = raw == null ? "" : raw.strip();
        if (reason.isEmpty() || reason.length() > REASON_MAX || reason.lines().count() > 1) {
            throw refused("'reason' is one line of up to " + REASON_MAX + " characters saying why");
        }
        return reason;
    }

    private ToolScreenStore.Row row(String server, String tool) {
        return store.row(server, tool)
                .orElseThrow(() -> refused("No Tool Screen was ever attached to '" + id(server, tool) + "'"));
    }

    static String html(byte[] file) {
        if (file.length > HTML_MAX_BYTES) {
            throw refused("The HTML is larger than 1 MB");
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file)).toString();
        } catch (CharacterCodingException e) {
            throw refused("The file is not HTML in UTF-8");
        }
        text = text.startsWith("\uFEFF") ? text.substring(1) : text;
        if (text.indexOf('\0') >= 0 || !HTML.matcher(text).find()) {
            throw refused("The file is not HTML in UTF-8");
        }
        List<String> outside = DraftScan.outsideReferences(Map.of("html", text), REFERENCES_SHOWN);
        if (!outside.isEmpty()) {
            throw refused("A Tool Screen loads nothing from outside — put every script, style, image and font inside "
                    + "the HTML. Found " + String.join("; ", outside));
        }
        if (TOOL_CALL.matcher(text).find()) {
            throw refused("A Tool Screen calls no tool — it draws the result it is given in ui/notifications/"
                    + "tool-result. Remove the tools/call request");
        }
        return text;
    }

    private Map<String, McpToolSpec> toolsOrEmpty(String person, McpServer server) {
        if (server == null || server.viaPc()) {
            return Map.of();
        }
        try {
            return tools(person, server, null);
        } catch (McpClientException e) {
            return Map.of();
        }
    }

    // 서버 하나에 곧바로 묻는다 — 여럿을 묶은 client 는 이름에 머리를 붙이고 outputSchema 를 싣지 않는다.
    private Map<String, McpToolSpec> tools(String person, McpServer server, PcRoute route) {
        HttpMcpClient client = HttpMcpClient.stateless(server.name(), server.listed(),
                tokens.supplier(person, server.url()), server.viaPc() ? route : null);
        try {
            Map<String, McpToolSpec> out = new HashMap<>();
            client.listTools().forEach(t -> out.putIfAbsent(t.name(), t));
            return out;
        } finally {
            client.close();
        }
    }

    private static String schemaOf(McpToolSpec spec) {
        if (spec.outputSchema().isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(spec.outputSchema());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("an output schema that is not JSON", e);
        }
    }

    // 칸의 순서는 뜻이 아니다 — 글이 아니라 JSON 으로 견준다.
    private static boolean sameSchema(String then, String now) {
        if (then == null || now == null) {
            return then == null && now == null;
        }
        try {
            JsonNode before = MAPPER.readTree(then);
            return before.equals(MAPPER.readTree(now));
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    private void holder(String person) {
        if (!permissions.admit(person, McpServerPermissions.MCP_SERVER_REGISTER)) {
            throw new Refused(true, "Tool Screens need the permission to register MCP Servers");
        }
    }

    private void record(String person, String server, String tool, String kind) {
        audit.record(new AuditEntry(Instant.now(), null, null, person, AuditEntry.Action.TOOL_SCREEN_CHANGED,
                "tool-screen:" + server + ":" + tool, null, kind, null, null));
    }

    private static Refused refused(String message) {
        return new Refused(false, message);
    }

    private static String iso(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC).toString();
    }
}
