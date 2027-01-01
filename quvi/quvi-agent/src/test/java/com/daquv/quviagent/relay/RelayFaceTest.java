package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — 엔진은 고정 주소와 그 턴의 일회용 토큰만 가진다: 토큰이 없거나 모르면 아무것도 전달되지 않고(401), 토큰은 해시로만
 * 저장되며 턴이 끝나거나 수명이 지나면 죽고, 엔진에 가는 설정에는 사람의 quvi 토큰이 없다.
 */
class RelayFaceTest {

    private static final String HUMAN_TOKEN = "human-quvi-token-7f3a91";

    /** 사람의 토큰을 들고 부른 것만 기록하는 upstream. */
    private static final class Upstream implements McpClient {
        final List<String> calls = new ArrayList<>();
        final List<String> tokensSeen = new ArrayList<>();

        @Override
        public List<McpToolSpec> listTools() {
            return List.of(new McpToolSpec("lookup", "look up", Map.of("type", "object")));
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            calls.add(toolName);
            tokensSeen.add(HUMAN_TOKEN);
            return new McpCallResult.Done("result for " + arguments.get("q"));
        }
    }

    private static final class Workflow implements GateWorkflow {
        @Override
        public String workflowId() {
            return "turn-1";
        }

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void emit(OrchestratorEvent event) {
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    }

    private final TestClock clock = new TestClock(Instant.parse("2026-12-14T00:00:00Z"));
    private final Relay relay = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none());
    private final Upstream upstream = new Upstream();
    private final RelayFace face = new RelayFace(relay);

    private WorkflowGrant openWorkflow() {
        return relay.openWorkflow("owner-1", "conv-1", new Workflow(), relay.gate("owner-1", "conv-1", upstream));
    }

    private static JsonNode rpc(String method, Object params) {
        return JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
    }

    private static JsonNode lookup(String q) {
        return rpc("tools/call", Map.of("name", "lookup", "arguments", Map.of("q", q)));
    }

    @Test
    void aMissingOrUnknownTokenIsRefusedAndNothingIsForwarded() {
        WorkflowGrant grant = openWorkflow();

        for (String header : new String[] {null, "", "Bearer", "Bearer ", "Bearer nope", "Basic abc",
                "Bearer " + grant.token() + "x", "Bearer " + HUMAN_TOKEN, grant.token()}) {
            RelayFace.Reply reply = face.handle(header, lookup("a"));
            assertThat(reply.status()).as("header=%s", header).isEqualTo(401);
            assertThat(reply.body().toString()).doesNotContain(HUMAN_TOKEN);
        }
        assertThat(upstream.calls).isEmpty();
    }

    @Test
    void aValidWorkflowTokenForwardsThroughTheGateWithThePersonsOwnUpstream() {
        WorkflowGrant grant = openWorkflow();

        RelayFace.Reply listed = face.handle("Bearer " + grant.token(), rpc("tools/list", Map.of()));
        assertThat(listed.body().path("result").path("tools").get(0).path("name").asText()).isEqualTo("lookup");

        RelayFace.Reply called = face.handle("Bearer " + grant.token(), lookup("revenue"));
        assertThat(called.status()).isEqualTo(200);
        assertThat(called.body().path("result").path("content").get(0).path("text").asText())
                .isEqualTo("result for revenue");
        assertThat(called.body().path("result").path("isError").asBoolean()).isFalse();
        assertThat(upstream.calls).containsExactly("lookup");
    }

    @Test
    void theTokenDiesWhenItIsTakenBack() {
        WorkflowGrant first = openWorkflow();
        assertThat(face.handle("Bearer " + first.token(), lookup("a")).status()).isEqualTo(200);
        relay.closeWorkflow("turn-1");
        assertThat(face.handle("Bearer " + first.token(), lookup("b")).status()).isEqualTo(401);
        assertThat(upstream.calls).hasSize(1);
    }

    @Test
    void aTurnLongerThanTheTokensLifetimeKeepsItsToolsAndTheLifetimeBoundsATokenNobodyHolds() {
        InMemoryWorkflowTokenStore shared = new InMemoryWorkflowTokenStore();
        Relay holder = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(), shared);
        WorkflowGrant grant = holder.openWorkflow("owner-1", "conv-1", new Workflow(), holder.gate("owner-1", "conv-1", upstream));
        Relay other = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(), shared);
        Duration past = RelaySettings.DEFAULT.tokenLifetime().plus(Duration.ofSeconds(1));

        clock.advance(past);
        assertThat(new RelayFace(other).handle("Bearer " + grant.token(), lookup("a")).status()).isEqualTo(401);
        assertThat(new RelayFace(holder).handle("Bearer " + grant.token(), lookup("a")).status()).isEqualTo(200);
        assertThat(new RelayFace(other).handle("Bearer " + grant.token(), lookup("a")).status())
                .as("known again to the others: held by an instance").isEqualTo(503);

        clock.advance(past);
        shared.deleteExpired(clock.instant());
        assertThat(new RelayFace(holder).handle("Bearer " + grant.token(), lookup("b")).status())
                .as("the clean-up took its row").isEqualTo(200);

        holder.closeWorkflow("turn-1");
        assertThat(new RelayFace(holder).handle("Bearer " + grant.token(), lookup("c")).status()).isEqualTo(401);
        assertThat(upstream.calls).hasSize(2);
    }

    @Test
    void aRestingTokenForwardsNothingUntilItIsBoundToTheNextTurn() {
        WorkflowGrant grant = openWorkflow();
        relay.restWorkflow("turn-1");

        RelayFace.Reply between = face.handle("Bearer " + grant.token(), lookup("a"));
        assertThat(between.status()).as("not 401: Claude Code would tell the model its token is wrong").isEqualTo(503);
        assertThat(between.body().path("error").asText()).isEqualTo("no_turn_running");
        assertThat(upstream.calls).isEmpty();

        relay.resumeWorkflow("turn-1", () -> new WorkflowBinding("owner-1", "conv-1", "turn-1",
                relay.gate("owner-1", "conv-1", upstream), new Workflow()));
        assertThat(face.handle("Bearer " + grant.token(), lookup("b")).status()).isEqualTo(200);

        relay.closeWorkflow("turn-1");
        relay.resumeWorkflow("turn-1", () -> {
            throw new AssertionError("a token taken back is not bound again");
        });
        assertThat(face.handle("Bearer " + grant.token(), lookup("c")).status()).isEqualTo(401);
    }

    @Test
    void onlyTheHashOfATokenIsStored() {
        InMemoryWorkflowTokenStore store = new InMemoryWorkflowTokenStore();
        Relay own = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(), store);
        WorkflowGrant grant = own.openWorkflow("owner-1", "conv-1", new Workflow(), own.gate("owner-1", "conv-1", upstream));

        assertThat(store.storedKeys()).hasSize(1);
        assertThat(store.storedKeys().iterator().next()).doesNotContain(grant.token()).hasSize(64);
        assertThat(grant.toString()).doesNotContain(grant.token());
    }

    @Test
    void aTokenIsValidOnEveryInstanceThatSharesTheStoreButOnlyTheOpeningInstanceForwards() {
        InMemoryWorkflowTokenStore shared = new InMemoryWorkflowTokenStore();
        Relay a = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(), shared);
        Relay b = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(), shared);
        WorkflowGrant grant = a.openWorkflow("owner-1", "conv-1", new Workflow(), a.gate("owner-1", "conv-1", upstream));

        // 다른 인스턴스에 닿으면 모르는 토큰(401)이 아니라 "다른 인스턴스의 턴"(503)이고, 아무것도 전달되지 않는다.
        RelayFace.Reply onB = new RelayFace(b).handle("Bearer " + grant.token(), lookup("x"));
        assertThat(onB.status()).isEqualTo(503);
        assertThat(upstream.calls).isEmpty();
        assertThat(new RelayFace(a).handle("Bearer " + grant.token(), lookup("x")).status()).isEqualTo(200);

        // 턴이 끝나면 모든 인스턴스에서 죽는다.
        a.closeWorkflow("turn-1");
        assertThat(new RelayFace(b).handle("Bearer " + grant.token(), lookup("y")).status()).isEqualTo(401);
    }

    @Test
    void whatGoesToAnEngineHoldsTheWorkflowTokenAndNeverThePersonsToken() {
        WorkflowGrant grant = openWorkflow();

        Map<String, Object> config = Relay.engineConfig(URI.create("http://127.0.0.1:8070/mcp-relay"), grant);
        String everything = config + " " + JsonMappers.DEFAULT.valueToTree(config) + " " + grant;

        assertThat(everything).contains(grant.token()).doesNotContain(HUMAN_TOKEN);
        assertThat(config.get("url")).isEqualTo("http://127.0.0.1:8070/mcp-relay");
        assertThat(grant.token()).doesNotContain(HUMAN_TOKEN);
    }

    @Test
    void theHttpFaceAnswers401WithABearerChallengeForAnUnknownToken() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RelayController(face)).build();
        WorkflowGrant grant = openWorkflow();

        mvc.perform(post(RelayFace.PATH).contentType(MediaType.APPLICATION_JSON)
                        .content(lookup("a").toString()))
                .andExpect(status().isUnauthorized()).andExpect(header().string("WWW-Authenticate", "Bearer"));
        mvc.perform(post(RelayFace.PATH).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + grant.token()).content(lookup("a").toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.content[0].text").value("result for a"));
        assertThat(upstream.calls).hasSize(1);
    }
}
