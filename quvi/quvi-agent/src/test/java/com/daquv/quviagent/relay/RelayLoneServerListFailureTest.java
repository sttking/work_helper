package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.mcp.ReusedReads;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — when the only attached server cannot give its tool list, the relay still answers with quring's own tools and the
 * list that server gave this session before, if any, and the person is told which server failed and why.
 *
 * Rule: AGH-A6
 */
class RelayLoneServerListFailureTest {

    private final TestClock clock = new TestClock(Instant.parse("2026-12-26T00:00:00Z"));
    private final Relay relay = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none());
    private final RelayFace face = new RelayFace(relay);
    private final McpServerSet.LastLists session = new McpServerSet.LastLists();
    private final List<OrchestratorEvent> told = new ArrayList<>();
    private RuntimeException failure;

    private final McpClient server = new McpClient() {
        @Override
        public List<McpToolSpec> listTools() {
            if (failure != null) {
                throw failure;
            }
            return List.of(new McpToolSpec("lookup", "server's lookup", Map.of("type", "object")));
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            return new McpCallResult.Done("from the server");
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
    };

    private WorkflowGrant turn(String id) {
        McpClient upstream = ReusedReads.of(List.of(new McpServerSet.Member("tickets", "tickets.example", server)), session,
                clock);
        return relay.openWorkflow("owner-1", "conv-1", new GateWorkflow() {
            @Override
            public String workflowId() {
                return id;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public void emit(OrchestratorEvent event) {
                told.add(event);
            }

            @Override
            public String modelNote(String toolCallId) {
                return null;
            }
        }, relay.gate("owner-1", "conv-1", upstream), own);
    }

    private JsonNode send(WorkflowGrant grant, String method, Object params) {
        JsonNode body = JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
        return face.handle("Bearer " + grant.token(), body).body();
    }

    private List<String> listed(WorkflowGrant grant) {
        List<String> names = new ArrayList<>();
        send(grant, "tools/list", Map.of()).path("result").path("tools").forEach(t -> names.add(t.path("name").asText()));
        return names;
    }

    private void assertToldOnceWhichServerAndWhy() {
        assertThat(told).singleElement().isInstanceOfSatisfying(OrchestratorEvent.EntryCompleted.class, e ->
                assertThat(e.entry()).isInstanceOfSatisfying(Entry.Failure.class, f -> {
                    assertThat(f.source()).isEqualTo("tickets.example");
                    assertThat(f.status()).isEqualTo(503);
                }));
    }

    @Test
    void withNoEarlierListQuringsOwnToolsStay() {
        failure = new McpClientException("tools/list refused").withHttpStatus(503);

        assertThat(listed(turn("turn-1"))).containsExactly("ListContexts");
        assertToldOnceWhichServerAndWhy();
    }

    @Test
    void theListOfAnEarlierTurnStandsAndItsToolsCanBeCalled_andARecoveredServerIsNoLongerNamed() {
        assertThat(listed(turn("turn-1"))).containsExactly("ListContexts", "lookup");
        assertThat(told).isEmpty();

        failure = new McpClientException("tools/list refused").withHttpStatus(503);
        WorkflowGrant later = turn("turn-2");
        assertThat(listed(later)).containsExactly("ListContexts", "lookup");
        assertToldOnceWhichServerAndWhy();
        assertThat(send(later, "tools/call", Map.of("name", "lookup", "arguments", Map.of()))
                .path("result").path("content").get(0).path("text").asText()).isEqualTo("from the server");

        failure = null;
        told.clear();
        assertThat(listed(later)).containsExactly("ListContexts", "lookup");
        assertThat(told).isEmpty();
    }

    @Test
    void aMissingConsentDoesNotStandOnTheEarlierList() {
        listed(turn("turn-1"));
        failure = new McpConsentRequired("tickets", "https://quring.example/consent");

        assertThat(listed(turn("turn-2"))).containsExactly("ListContexts");
        assertThat(told).singleElement().isInstanceOf(OrchestratorEvent.Notice.class);
    }
}
