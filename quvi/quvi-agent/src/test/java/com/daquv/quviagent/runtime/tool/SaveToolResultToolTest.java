package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the file holds what the server gave, whole and without the bytes of images, from one call that leaves the same Audit
 * Log line as calling the tool; it stands outside {@code outputs/}, so no answer carries it. A name that is no MCP tool of the
 * turn calls nothing, and a result too large to be drawn is not saved.
 *
 * Rule: TSC-I8
 */
class SaveToolResultToolTest {

    @TempDir
    Path root;

    private final List<Map<String, Object>> calls = new ArrayList<>();
    private final List<AuditEntry> audit = new ArrayList<>();
    private String text = "2 orders";

    private SessionWorkspaceService files() {
        return SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private JsonNode save(Map<String, Object> arguments) throws Exception {
        McpClient erp = new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of(new McpToolSpec("erp__ListOrders", "", Map.of()));
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> args, McpAnswer answer) {
                calls.add(args);
                JsonNode content = JsonMappers.DEFAULT.valueToTree(List.of(Map.of("type", "text", "text", text),
                        Map.of("type", "image", "mimeType", "image/png", "data", "AAAA")));
                return new McpCallResult.Done(text, JsonMappers.DEFAULT.valueToTree(Map.of("orders", List.of(1, 2))), List.of(),
                        List.of(), content);
            }
        };
        SaveToolResultTool tool = new SaveToolResultTool(new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), audit::add)
                .gate("ada", "conv-1", erp), Map.of("erp__ListOrders", new ToolScreenHandler.Target("erp", "ListOrders")),
                files(), "ada", "conv-1");
        return JsonMappers.DEFAULT.readTree(tool.execute(new WorkflowControl("wf-1", e -> { }), "c1",
                SaveToolResultTool.NAME, arguments));
    }

    @Test
    void theWholeResultOfOneAuditedCallIsSavedOutsideTheAnswersFiles() throws Exception {
        List<Workspace.Entry> before = files().list("ada", "conv-1");
        JsonNode saved = save(Map.of("tool", "erp__ListOrders", "arguments", Map.of("region", "west")));

        assertThat(saved.toString()).contains("tool-results/ListOrders.json").contains("erp/ListOrders");
        assertThat(calls).containsExactly(Map.of("region", "west"));
        assertThat(audit).anyMatch(a -> a.toString().contains("erp__ListOrders"));
        JsonNode file = JsonMappers.DEFAULT.readTree(Files.readString(files().resolve("ada", "conv-1",
                "tool-results/ListOrders.json").orElseThrow()));
        assertThat(file.path("server").asText() + "/" + file.path("tool").asText()).isEqualTo("erp/ListOrders");
        assertThat(file.path("input").path("region").asText()).isEqualTo("west");
        assertThat(file.path("structuredContent").path("orders")).hasSize(2);
        assertThat(file.path("content").get(0).path("text").asText()).isEqualTo("2 orders");
        assertThat(file.path("content").get(1).has("data")).isFalse();
        assertThat(Workspace.madeSince(before, files().list("ada", "conv-1"))).isEmpty();
    }

    @Test
    void aToolThatIsNotAnMcpToolOfThisTurnIsNotCalled() throws Exception {
        assertThat(save(Map.of("tool", "Bash", "arguments", Map.of())).path("success").asBoolean()).isFalse();
        assertThat(save(Map.of("arguments", Map.of())).path("success").asBoolean()).isFalse();
        assertThat(save(Map.of("tool", "erp__ListOrders", "arguments", Map.of(), "name", "a.html")).path("success").asBoolean())
                .isFalse();
        assertThat(calls).isEmpty();
    }

    @Test
    void aResultTooLargeToBeDrawnIsSaidSoAndNotSaved() throws Exception {
        text = "x".repeat(ToolResultStore.MAX_BYTES);

        assertThat(save(Map.of("tool", "erp__ListOrders", "arguments", Map.of())).toString()).contains("over 1 MB");
        assertThat(files().list("ada", "conv-1")).isEmpty();
    }
}
