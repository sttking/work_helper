package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * session 없는 revision 의 tool 이 호출을 넘어 이어 가는 것을 서버가 만든 handle 로 싣는다 — client 가 결과에서 받아 다음 호출의
 * 평범한 인자로 돌려준다. 서버는 그 사이에 아무것도 들고 있지 않는다.
 *
 * <p>handle 은 내용을 담은 채 서명된 문자열이다: 어느 instance 가 받아도 같은 답이고, 지울 저장소도 만료 청소도 없다. 서명은 그
 * 사람·그 표면에 묶여 남의 handle 이나 위조한 handle 을 거절한다. 내용(SQL 문장)은 그 사람이 이미 아는 것이라 감추지
 * 않는다.
 *
 * <p>함정: 옛 revision(session)의 tool 정의와 응답은 여기를 지나지 않는다 — 그 갈래는 session 이 번호를 들고 있다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpStatelessHandles {

    static final String PREFIX = "qh1.";
    static final long TTL_MS = 24 * 60 * 60_000L;
    static final String ARG_CURSOR = "cursor";
    static final String ARG_SUGGESTION_GROUP = "suggestionGroup";

    static final String TOOL_EXECUTE_SQL = ToolName.EXECUTE_SQL.wire();
    static final List<String> SUGGEST_TOOLS = Stream.of(ToolName.SUGGEST_ADD_EVAL_CASE, ToolName.SUGGEST_EDIT_EVAL_CASE,
            ToolName.SUGGEST_DELETE_EVAL_CASE).map(ToolName::wire).toList();

    private static final String KIND_SQL = "sql";
    private static final String KIND_GROUP = "group";
    // 화면 도구가 내준 파일 자원(McpExportFiles) — 주소의 이름 자리에 실린다.
    static final String KIND_FILE = "file";

    // seed 설명 가운데 session 이 번호를 들고 있다는 전제의 문장 — 이 revision 의 목록에서는 handle 의 문장으로 갈아 낀다.
    static final String SEED_SQL_READ_ON = "when rows remain, the response also has `resultIndex`, `nextOffset` and a "
            + "`notice` — read on by passing only that `resultIndex` and `nextOffset` as `offset`, which runs the same SQL "
            + "again and returns the rows from there; without an ORDER BY that fixes the row order, pages can repeat or miss "
            + "rows.";
    static final String SQL_READ_ON = "when rows remain, the response also has a `cursor` and a `notice` — read on by "
            + "passing only that `cursor`, which runs the same SQL again and returns the rows after the ones already returned "
            + "(nothing is kept between calls, so rows that changed in between can shift). A cursor expires after a day.";
    static final String SEED_SQL_OMIT = "Omit it when reading on with resultIndex";
    static final String SQL_OMIT = "Omit it when reading on with cursor";
    static final String SUGGEST_GROUP_NOTE = " The response carries `suggestionGroup`: pass it to the next Suggest call of "
            + "the same piece of work so the operator reviews those Suggestions as one list.";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final int SIGNATURE_BYTES = 16;

    private final McpSignedEnvelope envelope;
    private final Clock clock;

    @Autowired
    public McpStatelessHandles(McpOAuthSigningKey signingKey) {
        this(signingKey, Clock.systemUTC());
    }

    McpStatelessHandles(McpOAuthSigningKey signingKey, Clock clock) {
        this.envelope = new McpSignedEnvelope(signingKey, "quvi-mcp-handle-v1", SIGNATURE_BYTES);
        this.clock = clock;
    }

    /**
     * 한 tools/call 이 handle 에서 푼 것. {@code error} 가 있으면 tool 을 부르지 않고 그것을 결과로 낸다.
     *
     * @param groupId 이 호출의 상태 자리 이름 — Suggestion 이 이것으로 한 목록에 묶인다. 새 묶음이면 새로 뽑은 값
     */
    public record Call(Map<String, Object> arguments, String groupId, String seedSql, String error) {}

    // ── tools/list ──────────────────────────────────────────────────────────

    /** 목록의 tool 정의를 이 revision 의 것으로 — 계약: 받은 node 는 바꾸지 않는다(정적 catalog node 가 올 수 있다). */
    public JsonNode rewriteToolList(JsonNode result) {
        ObjectNode copy = result.deepCopy();
        JsonNode tools = copy.path("tools");
        if (!tools.isArray()) {
            return copy;
        }
        for (JsonNode tool : tools) {
            if (tool instanceof ObjectNode def) {
                rewrite(def);
            }
        }
        return copy;
    }

    private void rewrite(ObjectNode def) {
        String name = def.path("name").asText("");
        ObjectNode properties = propertiesOf(def);
        if (TOOL_EXECUTE_SQL.equalsIgnoreCase(name)) {
            def.put("description", replaced(name, def.path("description").asText(""), SEED_SQL_READ_ON, SQL_READ_ON));
            if (properties != null) {
                properties.remove("resultIndex");
                properties.remove("offset");
                if (properties.path("sql") instanceof ObjectNode sql) {
                    sql.put("description", sql.path("description").asText("").replace(SEED_SQL_OMIT, SQL_OMIT));
                }
                properties.set(ARG_CURSOR, stringProperty("The `cursor` of an earlier ExecuteSql response, to read the "
                        + "rows after the ones it returned. Pass it alone, without sql"));
            }
        } else if (isSuggest(name)) {
            def.put("description", def.path("description").asText("") + SUGGEST_GROUP_NOTE);
            if (properties != null) {
                properties.set(ARG_SUGGESTION_GROUP, stringProperty("The `suggestionGroup` of an earlier Suggest "
                        + "response in this piece of work; omit it to start a new list"));
            }
        }
    }

    // 못 찾으면 덧붙인다 — 옛 문장이 남아도 이 revision 이 읽는 법은 실린다. Branch 의 Tool Tuning 이 설명을 바꾸면 늘 이 길이라
    // 서버 결함으로 남기지 않는다. seed 문장이 바뀐 것은 기동 때 seedSentencesMissing 이 ERROR 로 알리고, 이 revision 의 목록을
    // 잠그는 test 가 build 에서 떨어뜨린다.
    private static String replaced(String tool, String description, String seedSentence, String sentence) {
        if (description.contains(seedSentence)) {
            return description.replace(seedSentence, sentence);
        }
        log.debug("MCP forward: {} 설명에 바꿔 낄 seed 문장이 없어 이어 읽기 안내를 덧붙인다", tool);
        return description + " " + sentence;
    }

    /**
     * 기동 때 seed 의 설명이 바꿔 낄 문장을 아직 담고 있는지 본다 — 못 찾으면 ERROR. seed 를 고치고 여기를 안 고치면 이 revision 의
     * client 가 session 의 번호로 이어 읽으라는 설명을 받는다(그 번호는 이 revision 에서 거절된다).
     */
    @PostConstruct
    void reportMissingSeedSentences() {
        List<String> missing = seedSentencesMissing(SeedManifest.readSeededToolDescriptions(),
                SeedManifest.readSeededToolParameters());
        if (!missing.isEmpty()) {
            log.error("MCP forward: seed 설명에 바꿔 낄 문장이 없다 — {}", missing);
        }
    }

    /** @return 못 찾은 (도구, 문장) — 비어 있으면 seed 와 맞물린다 */
    static List<String> seedSentencesMissing(Map<String, String> descriptions, Map<String, String> parameters) {
        List<String> missing = new ArrayList<>();
        check(missing, TOOL_EXECUTE_SQL, descriptions, SEED_SQL_READ_ON);
        check(missing, TOOL_EXECUTE_SQL, parameters, SEED_SQL_OMIT);
        return missing;
    }

    private static void check(List<String> missing, String tool, Map<String, String> texts, String sentence) {
        String text = texts.get(tool);
        if (text == null || !text.contains(sentence)) {
            missing.add(tool + ": " + sentence);
        }
    }

    private static ObjectNode propertiesOf(ObjectNode def) {
        JsonNode schema = def.path("inputSchema");
        if (!(schema instanceof ObjectNode s)) {
            return null;
        }
        return s.path("properties") instanceof ObjectNode p ? p : s.putObject("properties");
    }

    private static ObjectNode stringProperty(String description) {
        ObjectNode p = MAPPER.createObjectNode();
        p.put("type", "string");
        p.put("description", description);
        return p;
    }

    // ── tools/call ──────────────────────────────────────────────────────────

    public Call prepare(McpSurface surface, String userId, String tool, Map<String, Object> arguments) {
        return prepare(surface, userId, tool, arguments, null);
    }

    /** @param read 이 요청의 연결이 URL 로 읽는 Branch — 없으면 null(main) */
    public Call prepare(McpSurface surface, String userId, String tool, Map<String, Object> arguments,
                        McpBranchRead.Pin read) {
        Map<String, Object> args = new LinkedHashMap<>(arguments == null ? Map.of() : arguments);
        String groupId = null;
        try {
            if (TOOL_EXECUTE_SQL.equalsIgnoreCase(tool)) {
                if (args.containsKey("resultIndex") || args.containsKey("offset")) {
                    return rejected("This connection reads on with `cursor` — pass only the `cursor` of the earlier response.");
                }
                Object cursor = args.remove(ARG_CURSOR);
                if (cursor != null) {
                    if (args.get("sql") != null && !String.valueOf(args.get("sql")).isBlank()) {
                        return rejected("Pass `cursor` alone — without `sql`.");
                    }
                    ObjectNode opened = open(String.valueOf(cursor), KIND_SQL, surface, userId);
                    String elsewhere = readElsewhere(opened, read);
                    if (elsewhere != null) {
                        return rejected(elsewhere);
                    }
                    args.put("resultIndex", 0);
                    args.put("offset", opened.path("o").asInt(0));
                    return new Call(args, newGroup(), opened.path("q").asText(), null);
                }
            } else if (isSuggest(tool)) {
                Object group = args.remove(ARG_SUGGESTION_GROUP);
                if (group != null) {
                    groupId = open(String.valueOf(group), KIND_GROUP, surface, userId).path("g").asText();
                }
            }
        } catch (InvalidHandle e) {
            return rejected(e.getMessage());
        }
        return new Call(args, groupId != null ? groupId : newGroup(), null, null);
    }

    /** {@link Call#error()} 를 tools/call 의 결과로. */
    public JsonNode errorResult(Call call) {
        return McpToolSupport.toolResult(MAPPER, call.error(), true);
    }

    /** 이 호출의 상태 자리 — 아무 데도 두지 않고 요청이 끝나면 버린다. */
    public McpSession sessionFor(Call call, McpSurface surface, String userId, Long universeId) {
        McpSession session = new McpSession(call.groupId(), surface, userId, universeId, true, clock.millis());
        session.markCallScoped();
        if (call.seedSql() != null) {
            ExecuteSqlState state = stateOf(surface, session);
            state.seedExecutedSql(List.of(call.seedSql()));
        }
        return session;
    }

    /** tool 의 답에서 이어 갈 자리를 handle 로 바꿔 싣는다. 계약: 받은 node 는 바꾸지 않는다. */
    public JsonNode finish(McpSurface surface, String userId, String tool, Call call, McpSession session, JsonNode result) {
        JsonNode content = result.path("content");
        if (!content.isArray()) {
            return result;
        }
        // tool 의 JSON 은 첫 칸이 아닐 수 있다 — 사라진 Branch 를 알리는 notice 가 앞에 서고 Branch 안내가 뒤에 붙는다.
        // notice 는 JSON 이 아니라 건너뛰고, 안내는 tool 의 칸보다 뒤라 첫 JSON 칸이 tool 의 것이다.
        int at = -1;
        ObjectNode envelope = null;
        for (int i = 0; i < content.size() && envelope == null; i++) {
            if (!content.get(i).path("text").isTextual()) {
                continue;
            }
            try {
                if (MAPPER.readTree(content.get(i).path("text").asText()) instanceof ObjectNode o) {
                    envelope = o;
                    at = i;
                }
            } catch (Exception e) {
                // JSON 이 아닌 칸 — 다음 칸을 본다
            }
        }
        if (envelope == null) {
            return result;
        }
        if (!(envelope.path("data") instanceof ObjectNode data)) {
            return result;
        }
        if (TOOL_EXECUTE_SQL.equalsIgnoreCase(tool) && data.has("resultIndex")) {
            ExecuteSqlState state = stateOf(surface, session);
            String sql = state.executedSqlAt(data.path("resultIndex").asInt(-1));
            int next = data.path("nextOffset").asInt(0);
            data.remove("resultIndex");
            data.remove("nextOffset");
            if (sql != null) {
                ObjectNode payload = MAPPER.createObjectNode();
                payload.put("q", sql);
                payload.put("o", next);
                McpBranchRead.Pin read = session.getReadBranch();
                if (read != null) {
                    payload.put(CURSOR_BRANCH, read.versionId());
                    payload.put(CURSOR_BRANCH_NAME, read.name());
                }
                data.put(ARG_CURSOR, mint(KIND_SQL, surface, userId, payload));
                data.put("notice", "rows hold rows " + (data.path("offset").asInt(0) + 1) + " to " + next
                        + " and more follow — call ExecuteSql again with only this cursor to read on.");
            }
        } else if (isSuggest(tool) && envelope.path("success").asBoolean(false)) {
            ObjectNode payload = MAPPER.createObjectNode();
            payload.put("g", session.getSessionId());
            data.put(ARG_SUGGESTION_GROUP, mint(KIND_GROUP, surface, userId, payload));
        } else {
            return result;
        }
        ObjectNode minted = result.deepCopy();
        ((ObjectNode) minted.get("content").get(at)).put("text",
                McpToolSupport.withEnvelope(MAPPER, content.get(at).path("text").asText(), envelope));
        return minted;
    }

    // cursor 를 다시 돌리는 것은 그 문장을 지금 연결의 Version 에서 다시 읽는 것이다 — 다른 Version 의 연결에서 이어 읽으면 앞 page 와
    // 다른 정의로 읽은 행이 한 결과로 이어진다. Branch 를 싣지 않은 cursor(main 의 것, 이 칸이 생기기 전의 것)는 main 에서만 이어진다.
    private static String readElsewhere(ObjectNode cursor, McpBranchRead.Pin read) {
        Long issuedOn = cursor.hasNonNull(CURSOR_BRANCH) ? cursor.path(CURSOR_BRANCH).asLong() : null;
        Long readsNow = read == null ? null : read.versionId();
        if (Objects.equals(issuedOn, readsNow)) {
            return null;
        }
        String issued = issuedOn == null ? "main" : "Branch '" + cursor.path(CURSOR_BRANCH_NAME).asText() + "'";
        String now = read == null ? "main" : "Branch '" + read.name() + "'";
        return "This `cursor` reads on a result of " + issued + ", but this connection reads " + now
                + " — run the SQL again here without the cursor, or read on through a connection that reads " + issued
                + ".";
    }

    private static ExecuteSqlState stateOf(McpSurface surface, McpSession session) {
        // 명시 switch — "else = 다른 표면" 으로 두면 새 표면이 조용히 남의 state 를 물려받는다.
        return switch (surface) {
            case BOT -> session.botState();
            // 문 하나의 ExecuteSql 은 데이터 도구다 — 이름이 양쪽에 있으면 데이터 도구가 선다.
            case DATA, ONE -> session.dataState();
        };
    }

    // ── handle ──────────────────────────────────────────────────────────────

    // cursor 가 실은 Branch — 그것을 돌려준 연결이 URL 로 읽던 Branch 의 versionId 와 이름. main 이면 없다.
    private static final String CURSOR_BRANCH = "b";
    private static final String CURSOR_BRANCH_NAME = "bn";

    static final class InvalidHandle extends Exception {
        InvalidHandle(String message) {
            super(message);
        }
    }

    String mint(String kind, McpSurface surface, String userId, ObjectNode payload) {
        ObjectNode body = payload.deepCopy();
        body.put("k", kind);
        body.put("s", surface.name());
        body.put("u", userId);
        body.put("x", clock.millis() + TTL_MS);
        byte[] packed = deflate(McpToolSupport.serialize(MAPPER, body).getBytes(StandardCharsets.UTF_8));
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(packed);
        return PREFIX + envelope.seal(encoded);
    }

    ObjectNode open(String handle, String kind, McpSurface surface, String userId) throws InvalidHandle {
        String what = KIND_FILE.equals(kind) ? "resource"
                : "`" + (KIND_GROUP.equals(kind) ? ARG_SUGGESTION_GROUP : ARG_CURSOR) + "`";
        if (handle == null || !handle.startsWith(PREFIX)) {
            throw new InvalidHandle("This " + what + " is not one this server returned — pass the value from the earlier response as it is.");
        }
        String encoded = envelope.open(handle.substring(PREFIX.length())).orElseThrow(() -> new InvalidHandle(
                "This " + what + " is not one this server returned — pass the value from the earlier response as it is."));
        ObjectNode body;
        try {
            body = (ObjectNode) MAPPER.readTree(inflate(Base64.getUrlDecoder().decode(encoded)));
        } catch (Exception e) {
            throw new InvalidHandle("This " + what + " is not one this server returned.");
        }
        if (!kind.equals(body.path("k").asText()) || !surface.name().equals(body.path("s").asText())) {
            throw new InvalidHandle("This " + what + " came from another tool or server — pass the one this tool returned.");
        }
        if (!body.path("u").asText("").equals(userId)) {
            throw new InvalidHandle("This " + what + " was issued to someone else.");
        }
        if (body.path("x").asLong(0) < clock.millis()) {
            throw new InvalidHandle("This " + what + " has expired — start again without it.");
        }
        return body;
    }

    private static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        deflater.setInput(raw);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        while (!deflater.finished()) {
            out.write(buf, 0, deflater.deflate(buf));
        }
        deflater.end();
        return out.toByteArray();
    }

    // 상한을 둔다 — 서명이 맞아야 여기 오지만, 풀기는 서명 뒤라도 메모리를 정하지 않는다.
    private static String inflate(byte[] packed) throws DataFormatException {
        Inflater inflater = new Inflater(true);
        inflater.setInput(packed);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        while (!inflater.finished()) {
            int n = inflater.inflate(buf);
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                break;
            }
            out.write(buf, 0, n);
            if (out.size() > 1_000_000) {
                throw new DataFormatException("too large");
            }
        }
        inflater.end();
        return out.toString(StandardCharsets.UTF_8);
    }

    private static boolean isSuggest(String tool) {
        return SUGGEST_TOOLS.stream().anyMatch(t -> t.equalsIgnoreCase(tool));
    }

    private static String newGroup() {
        return UUID.randomUUID().toString();
    }

    private static Call rejected(String message) {
        return new Call(Map.of(), newGroup(), null,
                ToolResponse.error(ToolResponse.INVALID_ARGUMENT, message));
    }
}
