package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/**
 * invariant — a tool result Codex reports is kept as text of a bounded length: binary stands as its kind and size, and what is
 * cut off is counted at the end.
 * Rule: DL-I7
 */
class CodexToolResultHoldsNoBinaryTest {

    private static final int MAX = CodexItems.RESULT_MAX_CHARS;

    @Test
    void aLongCommandOutputIsCutAndSaysHowMuchIsMissing() {
        assertThat(command("x".repeat(MAX + 7))).isEqualTo("x".repeat(MAX) + "\n... [7 chars omitted]");
        assertThat(command("x".repeat(MAX))).isEqualTo("x".repeat(MAX));
    }

    @Test
    void aCutNeverSplitsACharacter() {
        assertThat(command("x".repeat(MAX - 1) + "\uD83D\uDE00")).isEqualTo("x".repeat(MAX - 1) + "\n... [2 chars omitted]");
    }

    @Test
    void anImageOfAnMcpResultIsKeptAsItsKindAndSize() {
        String base64 = Base64.getEncoder().encodeToString(new byte[3_000]);
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        result.putArray("content").add(block("text").put("text", "a chart"))
                .add(block("image").put("mimeType", "image/png").put("data", base64));

        assertThat(mcp("charts", result)).isEqualTo("a chart\n[IMAGE image/png, 3000 bytes]");
        assertThat(mcp(CodexItems.RELAY, result)).isEqualTo("a chart\n[IMAGE image/png, 3000 bytes]");
    }

    @Test
    void aLongStructuredContentIsCut() {
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        result.putArray("content");
        result.putObject("structuredContent").put("rows", "x".repeat(MAX));

        assertThat(mcp("charts", result)).startsWith("{\"rows\":\"xxx").endsWith("\n... [11 chars omitted]")
                .hasSize(MAX + "\n... [11 chars omitted]".length());
    }

    @Test
    void whatTheRelayAlreadyCutKeepsTheRelaysOwnWords() {
        String cutByRelay = "x".repeat(MAX) + "\n[truncated: 5 of 100005 characters omitted.]";
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode();
        result.putArray("content").add(block("text").put("text", cutByRelay));

        assertThat(mcp(CodexItems.RELAY, result)).isEqualTo(cutByRelay);
    }

    private static ObjectNode block(String type) {
        return JsonMappers.DEFAULT.createObjectNode().put("type", type);
    }

    private static String command(String output) {
        return result(block("commandExecution").put("command", "cat big").put("aggregatedOutput", output));
    }

    private static String mcp(String server, ObjectNode result) {
        ObjectNode item = block("mcpToolCall").put("server", server).put("tool", "draw");
        item.set("result", result);
        return result(item);
    }

    private static String result(ObjectNode item) {
        item.put("id", "c1").put("status", "completed");
        return ((Entry.ToolCall) CodexItems.entry(item, false, true).orElseThrow()).result();
    }
}
