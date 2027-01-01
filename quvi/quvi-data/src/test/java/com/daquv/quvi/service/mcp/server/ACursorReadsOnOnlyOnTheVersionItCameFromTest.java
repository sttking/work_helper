package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — on the stateless revision an ExecuteSql cursor carries the Branch its connection read, and reads
 * on only through a connection that reads the same Version: a Branch's cursor is refused on main and on another Branch
 * with a sentence naming both, a main cursor is refused on a Branch, and a cursor minted before cursors carried a
 * Branch reads on main only.
 *
 * Rule: MSF-ID16, MSF-I13
 */
class ACursorReadsOnOnlyOnTheVersionItCameFromTest {

    private static final String USER = "kim";
    private static final McpBranchRead.Pin FIX = new McpBranchRead.Pin(20L, "fix-sales");
    private static final McpBranchRead.Pin OTHER = new McpBranchRead.Pin(21L, "fix-cost");

    private final McpStatelessHandles handles = new McpStatelessHandles(
            new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
            Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void aBranchsCursorReadsOnOnlyOnThatBranch() throws Exception {
        String cursor = cursorFrom(FIX);

        assertThat(readOn(cursor, FIX).error()).isNull();
        assertThat(readOn(cursor, null).error()).contains("Branch 'fix-sales'").contains("reads main");
        assertThat(readOn(cursor, OTHER).error()).contains("Branch 'fix-sales'").contains("Branch 'fix-cost'");
    }

    @Test
    void aMainCursorIsRefusedOnABranch() throws Exception {
        String cursor = cursorFrom(null);

        assertThat(readOn(cursor, null).error()).isNull();
        assertThat(readOn(cursor, FIX).error()).contains("result of main").contains("Branch 'fix-sales'");
    }

    @Test
    void aCursorThatCarriesNoBranchReadsOnMainOnly() {
        ObjectNode payload = JsonMappers.DEFAULT.createObjectNode().put("q", "SELECT 1").put("o", 40);
        String old = handles.mint("sql", McpSurface.DATA, USER, payload);

        assertThat(readOn(old, null).error()).isNull();
        assertThat(readOn(old, FIX).error()).contains("result of main");
    }

    private McpStatelessHandles.Call readOn(String cursor, McpBranchRead.Pin read) {
        return handles.prepare(McpSurface.DATA, USER, "ExecuteSql", Map.of("cursor", cursor), read);
    }

    private String cursorFrom(McpBranchRead.Pin read) throws Exception {
        McpStatelessHandles.Call first = handles.prepare(McpSurface.DATA, USER, "ExecuteSql",
                Map.of("sql", "SELECT 1"), read);
        McpSession place = handles.sessionFor(first, McpSurface.DATA, USER, 1L);
        place.readBranch(read);
        int index = place.dataState().recordExecutedSql("SELECT 1");
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text",
                "{\"success\":true,\"data\":{\"rows\":[],\"offset\":0,\"resultIndex\":" + index
                        + ",\"nextOffset\":40}}");
        JsonNode answered = handles.finish(McpSurface.DATA, USER, "ExecuteSql", first, place, result);
        JsonNode data = JsonMappers.DEFAULT.readTree(answered.path("content").get(0).path("text").asText())
                .path("data");
        return data.path("cursor").asText();
    }
}
