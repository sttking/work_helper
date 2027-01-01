package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the relay offers an orchestrator quring's own tools beside the attached servers' tools, and a call to one of quring's
 * own never reaches a server; where both name a tool, quring's is the one, as in the self-run loop.
 *
 * Rule: AGH-I31, AGH-I37, SBX-I9
 */
class RelayBuiltinToolsTest {

    private final TestClock clock = new TestClock(Instant.parse("2026-12-20T00:00:00Z"));
    private final Relay relay = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none());
    private final RelayFace face = new RelayFace(relay);
    private final List<String> serverCalls = new ArrayList<>();

    private List<McpCallResult.Image> images = List.of();
    private boolean imagesOpen = true;
    private String hidden;

    private final McpClient upstream = new McpClient() {
        @Override
        public List<McpToolSpec> listTools() {
            return List.of(new McpToolSpec("lookup", "server's lookup", Map.of("type", "object")),
                    new McpToolSpec("ListContexts", "the server's own with the same name", Map.of("type", "object")));
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            serverCalls.add(toolName);
            return new McpCallResult.Done("from the server", null, List.of(), images);
        }
    };

    private final BuiltinTools own = new BuiltinTools() {
        @Override
        public List<McpToolSpec> specs() {
            return List.of(new McpToolSpec("ListContexts", "quring's", Map.of("type", "object")));
        }

        @Override
        public boolean offers(String name) {
            return name.equals("ListContexts");
        }

        @Override
        public String call(String toolCallId, String name, Map<String, Object> arguments) {
            return "from quring";
        }

        @Override
        public boolean showsImages() {
            return imagesOpen;
        }

        @Override
        public boolean hides(String servedTool) {
            return servedTool.equals(hidden);
        }

        @Override
        public String instructions() {
            return "Today's date: 20261221";
        }
    };

    private static final class Turn implements GateWorkflow {
        private final String id;

        Turn() {
            this("turn-1");
        }

        Turn(String id) {
            this.id = id;
        }

        public String workflowId() {
            return id;
        }

        public boolean isCancelled() {
            return false;
        }

        public void emit(OrchestratorEvent event) {
        }

        public String modelNote(String toolCallId) {
            return null;
        }
    }

    private JsonNode send(WorkflowGrant grant, String method, Object params) {
        JsonNode body = JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
        return face.handle("Bearer " + grant.token(), body).body();
    }

    @Test
    void theListHasQuringsToolsAndTheServersAndQuringsOneWinsTheSameName() {
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Turn(), relay.gate("owner-1", "conv-1", upstream),
                own);

        JsonNode tools = send(grant, "tools/list", Map.of()).path("result").path("tools");

        List<String> names = new ArrayList<>();
        tools.forEach(t -> names.add(t.path("name").asText()));
        assertThat(names).containsExactlyInAnyOrder("ListContexts", "lookup");
        tools.forEach(t -> {
            if (t.path("name").asText().equals("ListContexts")) {
                assertThat(t.path("description").asText()).isEqualTo("quring's");
            }
        });
    }

    @Test
    void aServersToolThatAToolOfQuringsCallsInItsPlaceIsNeitherListedNorCalled() {
        hidden = "lookup";
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Turn(), relay.gate("owner-1", "conv-1", upstream),
                own);

        assertThat(send(grant, "tools/list", Map.of()).path("result").path("tools")).hasSize(1);
        assertThat(send(grant, "tools/call", Map.of("name", "lookup", "arguments", Map.of())).has("error")).isTrue();
        assertThat(serverCalls).isEmpty();
    }

    @Test
    void anImageOfAServersResultIsHandedOnOnlyWhereImagesAreOpenToThePerson() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 7};
        images = List.of(new McpCallResult.Image("image/jpeg", png));
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Turn(), relay.gate("owner-1", "conv-1", upstream),
                own);

        JsonNode open = send(grant, "tools/call", Map.of("name", "lookup", "arguments", Map.of())).path("result").path("content");
        assertThat(open.get(0).path("text").asText()).isEqualTo("from the server");
        assertThat(open.get(1).path("type").asText()).isEqualTo("image");
        assertThat(open.get(1).path("mimeType").asText()).as("the bytes decide the format").isEqualTo("image/png");
        assertThat(open.get(1).path("data").asText()).isEqualTo(Base64.getEncoder().encodeToString(png));

        imagesOpen = false;
        JsonNode closed = send(grant, "tools/call", Map.of("name", "lookup", "arguments", Map.of())).path("result").path("content");
        assertThat(closed).hasSize(1);
        assertThat(closed.get(0).path("text").asText()).contains("from the server").contains("were not shown");
    }

    @Test
    void aCallToQuringsToolStaysInQuringAndAServersToolStillGoesToTheServer() {
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Turn(), relay.gate("owner-1", "conv-1", upstream),
                own);

        JsonNode mine = send(grant, "tools/call", Map.of("name", "ListContexts", "arguments", Map.of()));
        JsonNode theirs = send(grant, "tools/call", Map.of("name", "lookup", "arguments", Map.of()));

        assertThat(mine.path("result").path("content").get(0).path("text").asText()).isEqualTo("from quring");
        assertThat(theirs.path("result").path("content").get(0).path("text").asText()).isEqualTo("from the server");
        assertThat(serverCalls).containsExactly("lookup");
    }

    @Test
    void theInstructionsOfTheTurnRideOnInitializeAndAreAbsentWhenThereAreNone() {
        WorkflowGrant with = relay.openWorkflow("owner-1", "conv-1", new Turn(), relay.gate("owner-1", "conv-1", upstream), own);
        WorkflowGrant without = relay.openWorkflow("owner-1", "conv-2", new Turn("turn-2"), relay.gate("owner-1", "conv-2", upstream));

        assertThat(send(with, "initialize", Map.of()).path("result").path("instructions").asText())
                .isEqualTo("Today's date: 20261221");
        assertThat(send(without, "initialize", Map.of()).path("result").has("instructions")).isFalse();
    }

    @Test
    void aTurnWithoutQuringsToolsOffersOnlyTheServers() {
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Turn(), relay.gate("owner-1", "conv-1", upstream));

        JsonNode tools = send(grant, "tools/list", Map.of()).path("result").path("tools");

        assertThat(tools).hasSize(2);
        assertThat(tools.get(0).path("description").asText()).startsWith("server's");
    }
}
