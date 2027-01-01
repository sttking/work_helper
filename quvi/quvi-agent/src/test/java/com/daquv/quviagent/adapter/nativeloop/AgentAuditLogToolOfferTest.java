package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.AuditApi;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.AuditLogAccess;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.tool.audit.ReadAgentAuditLogTool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — a turn offers ReadAgentAuditLog by name under the Audit Log group only when the person who opened it reads
 * quring's Audit Log, beside the data server's tools and never hiding one; a Group turns it off like any tool; a
 * call reads as the turn's person and its page goes back to the model as one result.
 *
 * Rule: AU-C14
 */
class AgentAuditLogToolOfferTest {

    private static final String NAME = ReadAgentAuditLogTool.NAME;

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private AuditLogAccess access;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("AskData", "ReadAuditLog");
        access = mock(AuditLogAccess.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private List<LlmRequest> turn(ScriptedLlm llm, ToolRules rules) throws InterruptedException {
        TestClock clock = new TestClock(Instant.parse("2026-12-16T00:00:00Z"));
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock)
                .withAuditLog(access).withToolRules((person, universe) -> rules)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "t"), CredentialSource.none(), SandboxTier.TIER_0, "ann"));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("who changed the app?"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
        return llm.requests;
    }

    private static ScriptedLlm answering() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("ok");
    }

    @Test
    void aReaderIsOfferedItByNameUnderTheAuditLogGroup_besideTheDataServersOwnAuditLogRead() throws Exception {
        when(access.reads("ann")).thenReturn(true);

        LlmRequest request = turn(answering(), ToolRules.NONE).get(0);

        assertThat(ScriptedLlm.linkedTools(request)).contains(NAME, "ReadAuditLog");
        assertThat(request.getSystemPrompt()).contains("- Audit Log: " + NAME + " — When asking who signed in");
    }

    @Test
    void aPersonWhoDoesNotReadItIsNotOffered() throws Exception {
        when(access.reads("ann")).thenReturn(false);

        LlmRequest request = turn(answering(), ToolRules.NONE).get(0);

        assertThat(ScriptedLlm.linkedTools(request)).doesNotContain(NAME).contains("ReadAuditLog");
    }

    @Test
    void aGroupTurnsItOff() throws Exception {
        when(access.reads("ann")).thenReturn(true);

        LlmRequest request = turn(answering(), new ToolRules(Set.of(NAME), Set.of())).get(0);

        assertThat(ScriptedLlm.linkedTools(request)).doesNotContain(NAME);
        assertThat(request.getTools()).extracting(ToolDefinition::getName).doesNotContain(NAME);
    }

    @Test
    void aCallReadsAsTheTurnsPersonAndItsPageGoesBackToTheModel() throws Exception {
        when(access.reads("ann")).thenReturn(true);
        AuditApi.AuditLine line = new AuditApi.AuditLine("a-1", Instant.parse("2026-12-15T23:00:00Z").toEpochMilli(),
                "bo", "PRESET_CHANGED", "EDIT", "preset:p-1:org", true, "update", null, null, null, null, null);
        when(access.read(eq("ann"), any())).thenReturn(Optional.of(new AuditLogAccess.Read(
                new AuditApi.AuditPage(List.of(line), 0, 20, false),
                new AuditApi.AuditCounts(1, 1, Map.of("EDIT", 1L, "LOGIN", 0L), 0))));
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenLoad(NAME)
                .thenTool("c2", NAME, Map.of("actionKind", "EDIT")).thenText("bo changed it");

        List<LlmRequest> requests = turn(llm, ToolRules.NONE);

        JsonNode result = new ObjectMapper().readTree(toolResult(requests.get(requests.size() - 1), "c2"));
        JsonNode body = result.path("data").path("body");
        assertThat(result.path("data").path("view").asText()).isEqualTo("changes");
        assertThat(body.path("totalElements").asLong()).isEqualTo(1L);
        assertThat(body.path("actionKindCounts").size()).isEqualTo(1);
        assertThat(body.path("lines").get(0).path("actor").asText()).isEqualTo("bo");
        assertThat(body.path("lines").get(0).path("loggedAt").asText()).as("the turn's time zone")
                .isEqualTo("2026-12-16T08:00:00+09:00");
    }

    private static String toolResult(LlmRequest request, String callId) {
        return request.getMessages().stream().filter(m -> "tool".equals(m.getRole()) && callId.equals(m.getToolCallId()))
                .map(LlmMessage::getContent).findFirst().orElseThrow();
    }
}
