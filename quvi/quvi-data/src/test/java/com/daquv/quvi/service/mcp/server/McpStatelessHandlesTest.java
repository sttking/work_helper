package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — session 없는 revision 에서 호출을 넘어 이어 가는 것은 서버가 만든 handle 이 결과로 나가 인자로 돌아와야만
 * 이어지고, 서버는 그 사이에 아무것도 들고 있지 않다.
 * <ul>
 *   <li>이 revision 의 목록은 session 이 번호를 든다는 전제(resultIndex·nextOffset·offset)를 보이지 않고 handle 칸을 보인다</li>
 *   <li>ExecuteSql 의 cursor 는 다른 instance·새 상태 자리에서도 같은 문장의 다음 자리를 가리킨다</li>
 *   <li>handle 은 받은 사람·표면에 묶인다 — 남의 것, 고친 것, 만료된 것은 거절이다</li>
 *   <li>Suggestion 묶음은 돌려준 handle 로만 이어진다</li>
 * </ul>
 *
 * Rule: MSF-I13
 */
class McpStatelessHandlesTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    private final McpOAuthSigningKey signingKey = new McpOAuthSigningKey(KEY, null);
    private final McpStatelessHandles handles = new McpStatelessHandles(signingKey, Clock.fixed(NOW, ZoneOffset.UTC));

    /**
     * 잠그는 것은 상수가 아니라 내보내는 목록이다 — seed 의 설명이 바뀌어 문장 바꾸기가 조용히 빗나가면 이 revision 의 client 가
     * session 의 번호로 이어 읽으라는 설명을 받는다. 그 모양이 목록에 하나라도 남으면 떨어진다.
     */
    @Test
    void theListOfThisRevisionCarriesNoSessionEraReadingInstructions() throws Exception {
        String[] tools = {"ExecuteSql", "SuggestAddEvalCase", "SuggestEditEvalCase", "SuggestDeleteEvalCase"};
        ObjectNode list = MAPPER.createObjectNode();
        ArrayNode defs = list.putArray("tools");
        for (String name : tools) {
            defs.add(seedTool(name));
        }
        JsonNode rewritten = handles.rewriteToolList(list);

        for (JsonNode def : rewritten.path("tools")) {
            String name = def.path("name").asText();
            String text = def.toString();
            assertThat(text).as(name).doesNotContain("resultIndex").doesNotContain("nextOffset")
                    .doesNotContain("offset=nextOffset");
            assertThat(text.toLowerCase()).as(name).doesNotContain("the session");
            JsonNode props = def.path("inputSchema").path("properties");
            if (name.startsWith("Suggest")) {
                assertThat(props.has("suggestionGroup")).as(name).isTrue();
                assertThat(def.path("description").asText()).as(name).contains("suggestionGroup");
            } else {
                assertThat(props.has("cursor")).as(name).isTrue();
                assertThat(props.has("offset")).as(name).isFalse();
                assertThat(def.path("description").asText()).as(name).contains("cursor");
            }
        }
        // 받은 목록은 그대로다 — 옛 revision 이 같은 catalog node 를 쓴다.
        assertThat(list.path("tools").get(0).path("inputSchema").path("properties").has("resultIndex")).isTrue();
    }

    /** 기동 때 대조하는 문장들이 지금의 seed 에 실제로 있다 — 없으면 기동이 ERROR 를 남긴다. */
    @Test
    void everySentenceTheRewriteReplacesIsInTheSeed() {
        assertThat(McpStatelessHandles.seedSentencesMissing(SeedManifest.readSeededToolDescriptions(),
                SeedManifest.readSeededToolParameters())).isEmpty();
    }

    @Test
    void anExecuteSqlCursorCarriesTheStatementToAFreshStatePlace() throws Exception {
        McpStatelessHandles.Call first = handles.prepare(McpSurface.DATA, "kim", "ExecuteSql", Map.of("sql", "SELECT 1"));
        McpSession firstPlace = handles.sessionFor(first, McpSurface.DATA, "kim", 1L);
        int index = firstPlace.dataState().recordExecutedSql("SELECT 1");
        JsonNode answered = handles.finish(McpSurface.DATA, "kim", "ExecuteSql", first, firstPlace,
                toolResult("{\"success\":true,\"data\":{\"rows\":[],\"offset\":0,\"resultIndex\":" + index
                        + ",\"nextOffset\":40,\"notice\":\"x\"}}"));
        JsonNode data = dataOf(answered);
        assertThat(data.has("resultIndex")).isFalse();
        assertThat(data.has("nextOffset")).isFalse();
        String cursor = data.path("cursor").asText();
        assertThat(cursor).startsWith("qh1.");

        // 새 상태 자리(다른 요청, 다른 instance) — 들고 있는 것이 없어도 cursor 하나로 이어진다.
        McpStatelessHandles.Call next = handles.prepare(McpSurface.DATA, "kim", "ExecuteSql", Map.of("cursor", cursor));
        assertThat(next.error()).isNull();
        assertThat(next.arguments()).containsEntry("resultIndex", 0).containsEntry("offset", 40);
        McpSession nextPlace = handles.sessionFor(next, McpSurface.DATA, "kim", 1L);
        assertThat(nextPlace.dataState().executedSqlAt(0)).isEqualTo("SELECT 1");
    }

    @Test
    void theTextAToolTuningRuleAppendedStaysAfterACursorIsMinted() {
        McpStatelessHandles.Call first = handles.prepare(McpSurface.DATA, "kim", "ExecuteSql", Map.of("sql", "SELECT 1"));
        McpSession place = handles.sessionFor(first, McpSurface.DATA, "kim", 1L);
        int index = place.dataState().recordExecutedSql("SELECT 1");

        JsonNode answered = handles.finish(McpSurface.DATA, "kim", "ExecuteSql", first, place,
                toolResult("{\"success\":true,\"data\":{\"offset\":0,\"resultIndex\":" + index
                        + ",\"nextOffset\":40}}\n\nState the unit."));

        assertThat(answered.path("content").get(0).path("text").asText())
                .contains("qh1.").endsWith("}\n\nState the unit.");
    }

    @Test
    void aCursorIsStillMintedWhenANoticeOpensTheResultAndABranchNoteClosesIt() throws Exception {
        McpStatelessHandles.Call first = handles.prepare(McpSurface.BOT, "kim", "ExecuteSql", Map.of("sql", "SELECT 1"));
        McpSession place = handles.sessionFor(first, McpSurface.BOT, "kim", 1L);
        int index = place.botState().recordExecutedSql("SELECT 1");
        ObjectNode result = (ObjectNode) toolResult("{\"success\":true,\"data\":{\"offset\":0,\"resultIndex\":" + index
                + ",\"nextOffset\":40}}");
        ArrayNode content = (ArrayNode) result.get("content");
        content.insertObject(0).put("type", "text").put("text", "The Branch you worked on was merged — this call ran on main.");
        content.addObject().put("type", "text").put("text", "{\"branch\":{\"name\":\"b1\"}}");

        JsonNode answered = handles.finish(McpSurface.BOT, "kim", "ExecuteSql", first, place, result);

        assertThat(answered.path("content")).hasSize(3);
        assertThat(answered.path("content").get(0).path("text").asText()).startsWith("The Branch you worked on");
        assertThat(answered.path("content").get(2).path("text").asText()).contains("\"branch\"");
        JsonNode data = MAPPER.readTree(answered.path("content").get(1).path("text").asText()).path("data");
        assertThat(data.path("cursor").asText()).startsWith("qh1.");
        assertThat(data.has("resultIndex")).isFalse();
        assertThat(data.has("nextOffset")).isFalse();
    }

    @Test
    void aHandleIsBoundToItsPersonAndSurfaceAndIsNotForgeable() throws Exception {
        String cursor = sqlCursor("kim");
        assertThat(handles.prepare(McpSurface.DATA, "lee", "ExecuteSql", Map.of("cursor", cursor)).error())
                .contains("someone else");
        assertThat(handles.prepare(McpSurface.BOT, "kim", "ExecuteSql", Map.of("cursor", cursor)).error())
                .contains("another tool or server");
        String tampered = cursor.substring(0, cursor.length() - 2) + (cursor.endsWith("AA") ? "BB" : "AA");
        assertThat(handles.prepare(McpSurface.DATA, "kim", "ExecuteSql", Map.of("cursor", tampered)).error())
                .contains("not one this server returned");
        assertThat(handles.prepare(McpSurface.DATA, "kim", "ExecuteSql", Map.of("resultIndex", 0)).error())
                .contains("cursor");

        McpStatelessHandles later = new McpStatelessHandles(signingKey,
                Clock.fixed(NOW.plus(Duration.ofDays(2)), ZoneOffset.UTC));
        assertThat(later.prepare(McpSurface.DATA, "kim", "ExecuteSql", Map.of("cursor", cursor)).error())
                .contains("expired");
    }

    @Test
    void suggestionsStayInOneListOnlyThroughTheReturnedGroup() throws Exception {
        McpStatelessHandles.Call first = handles.prepare(McpSurface.BOT, "kim", "SuggestAddEvalCase", Map.of());
        McpSession place = handles.sessionFor(first, McpSurface.BOT, "kim", 1L);
        String group = dataOf(handles.finish(McpSurface.BOT, "kim", "SuggestAddEvalCase", first, place,
                toolResult("{\"success\":true,\"data\":{\"applied\":false,\"id\":\"s1\"}}")))
                .path("suggestionGroup").asText();

        Map<String, Object> args = new LinkedHashMap<>();
        args.put("suggestionGroup", group);
        McpStatelessHandles.Call again = handles.prepare(McpSurface.BOT, "kim", "SuggestAddEvalCase", args);
        assertThat(again.arguments()).doesNotContainKey("suggestionGroup");
        assertThat(handles.sessionFor(again, McpSurface.BOT, "kim", 1L).getSessionId()).isEqualTo(place.getSessionId());

        McpStatelessHandles.Call fresh = handles.prepare(McpSurface.BOT, "kim", "SuggestAddEvalCase", Map.of());
        assertThat(fresh.groupId()).isNotEqualTo(place.getSessionId());
    }

    private String sqlCursor(String userId) throws Exception {
        McpStatelessHandles.Call call = handles.prepare(McpSurface.DATA, userId, "ExecuteSql", Map.of("sql", "SELECT 1"));
        McpSession place = handles.sessionFor(call, McpSurface.DATA, userId, 1L);
        int index = place.dataState().recordExecutedSql("SELECT 1");
        return dataOf(handles.finish(McpSurface.DATA, userId, "ExecuteSql", call, place,
                toolResult("{\"success\":true,\"data\":{\"offset\":0,\"resultIndex\":" + index + ",\"nextOffset\":10}}")))
                .path("cursor").asText();
    }

    private static JsonNode toolResult(String text) {
        return McpToolSupport.toolResult(MAPPER, text, false);
    }

    private static JsonNode dataOf(JsonNode result) throws Exception {
        return MAPPER.readTree(result.path("content").get(0).path("text").asText()).path("data");
    }

    /** seed 의 정의 그대로 — 이 revision 의 문장 교체가 실제 설명에 맞물리는지 본다. */
    private static ObjectNode seedTool(String name) throws Exception {
        try (InputStream in = McpStatelessHandlesTest.class.getClassLoader().getResourceAsStream("seed/tools.yaml")) {
            JsonNode manifest = JsonMappers.YAML.readTree(in);
            for (JsonNode tool : manifest.path("tools")) {
                if (name.equals(tool.path("name").asText())) {
                    ObjectNode def = MAPPER.createObjectNode();
                    def.put("name", name);
                    def.put("description", tool.path("description").asText());
                    def.set("inputSchema", MAPPER.readTree(tool.path("parameters").asText()));
                    return def;
                }
            }
        }
        throw new IllegalStateException("no seed tool " + name);
    }
}
