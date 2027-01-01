package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.nativeloop.SessionRestoreTest.EventCollector;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a compaction does not take the work back: the plan the model sees after it is the plan as it stood when the
 * conversation was folded, never the one the turn opened with, and a tool the conversation was using stays callable without
 * another {@code LoadTools}. Both hold in a session reopened from the database.
 *
 * Rule: AGH-I27
 */
@SpringBootTest
class CompactionCarriesPlanAndToolsTest {

    private static final String ADA = "person:ada";
    private static final int OVER_BUDGET = 5_000;

    @Autowired
    private SessionStore store;

    private final List<OrchestratorSession> sessions = new ArrayList<>();
    private FakeMcpServer mcp;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
        mcp.close();
    }

    private OrchestratorSession open(ScriptedLlm llm, String conversation, String sessionName, EventCollector events) {
        OrchestratorSession session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(), store).open(
                new OpenRequest(conversation, Optional.ofNullable(sessionName), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(), SandboxTier.TIER_0, ADA));
        session.events().subscribe(events);
        sessions.add(session);
        return session;
    }

    private static String newConversation() {
        return "conv-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, 4_000, 1_000));
    }

    private static void tool(ScriptedLlm llm, String id, String name, Map<String, Object> args, int inputTokens) {
        llm.then(r -> ScriptedLlm.withUsage(LlmResponse.ofToolCalls(List.of(ScriptedLlm.call(id, name, args)), null,
                "raw"), inputTokens));
    }

    private static void text(ScriptedLlm llm, String answer, int inputTokens) {
        llm.then(r -> ScriptedLlm.withUsage(LlmResponse.ofText(answer, "raw"), inputTokens));
    }

    private static Map<String, Object> plan(String first, String second) {
        return Map.of("todos", List.of(Map.of("content", "load the ledger", "status", first),
                Map.of("content", "write the draft", "status", second)));
    }

    private static LlmRequest lastCall(ScriptedLlm llm) {
        List<LlmRequest> calls = llm.requests.stream().filter(r -> !ScriptedLlm.isSummary(r)).toList();
        return calls.get(calls.size() - 1);
    }

    private static List<String> offered(LlmRequest request) {
        return request.getTools().stream().map(ToolDefinition::getName).toList();
    }

    private static String allText(LlmRequest request) {
        StringBuilder sb = new StringBuilder();
        request.getMessages().forEach(m -> sb.append(m.getContent()).append('\n'));
        return sb.toString();
    }

    /** 계획을 세운 턴과, 그 계획을 진행하다 도중에 접히는 턴. */
    private OrchestratorSession foldedMidTurn(ScriptedLlm llm, String conversation) throws Exception {
        tool(llm, "a1", "LoadTools", Map.of("names", List.of("UpdatePlan", "lookup", "odd")), 100);
        tool(llm, "a2", "UpdatePlan", plan("in_progress", "pending"), 100);
        text(llm, "planned", 100);
        tool(llm, "b1", "UpdatePlan", plan("completed", "in_progress"), 100);
        tool(llm, "b2", "lookup", Map.of("q", "r1"), 100);
        tool(llm, "b3", "lookup", Map.of("q", "r2"), OVER_BUDGET);
        text(llm, "done", 100);
        EventCollector events = new EventCollector();
        OrchestratorSession session = open(llm, conversation, null, events);
        session.say(new UserInput("make a plan", ADA));
        events.awaitCompleted(1);
        session.say(new UserInput("go on", ADA));
        events.awaitCompleted(2);
        return session;
    }

    @Test
    void aFoldWithinTheTurnShowsThePlanAsItStoodThenAndKeepsTheToolsInUse() throws Exception {
        ScriptedLlm llm = llm();
        foldedMidTurn(llm, newConversation());

        LlmRequest after = lastCall(llm);
        assertThat(after.getMessages().get(0).getContent()).startsWith(ContextCompactor.MID_TURN_SUMMARY_HEADER);
        assertThat(allText(after)).contains("- [done] load the ledger", "- [in progress] write the draft")
                .doesNotContain("- [in progress] load the ledger", "- [pending] write the draft");
        // odd 는 펼쳤지만 부르지 않았다 — 나르지 않는다.
        assertThat(offered(after)).contains("lookup", "UpdatePlan").doesNotContain("odd");
    }

    @Test
    void aSessionReopenedAfterTheFoldStillHasThePlanOnceAndTheTools() throws Exception {
        String conversation = newConversation();
        OrchestratorSession first = foldedMidTurn(llm(), conversation);
        String sessionName = first.orchestratorSessionId();
        first.close();

        ScriptedLlm secondLife = llm();
        text(secondLife, "next", 100);
        EventCollector events = new EventCollector();
        open(secondLife, conversation, sessionName, events).say(new UserInput("continue", ADA));
        events.awaitCompleted(1);

        LlmRequest reopened = lastCall(secondLife);
        assertThat(ScriptedLlm.lastUserText(reopened)).contains("- [done] load the ledger", "continue");
        assertThat(allText(reopened)).containsOnlyOnce("- [done] load the ledger");
        assertThat(offered(reopened)).contains("lookup", "UpdatePlan");
    }

    @Test
    void aFoldBetweenTurnsKeepsTheToolsInUseAndShowsThePlanOnce() throws Exception {
        ScriptedLlm llm = llm();
        tool(llm, "a1", "LoadTools", Map.of("names", List.of("UpdatePlan")), 100);
        tool(llm, "a2", "UpdatePlan", plan("completed", "in_progress"), 100);
        text(llm, "one", 100);
        text(llm, "two", 100);
        text(llm, "three", OVER_BUDGET);
        text(llm, "four", 100);
        EventCollector events = new EventCollector();
        OrchestratorSession session = open(llm, newConversation(), null, events);
        for (int turn = 1; turn <= 4; turn++) {
            session.say(new UserInput("question " + turn, ADA));
            events.awaitCompleted(turn);
        }

        LlmRequest after = lastCall(llm);
        assertThat(after.getMessages().get(0).getContent()).startsWith(ContextCompactor.SUMMARY_HEAD);
        assertThat(offered(after)).contains("UpdatePlan");
        assertThat(allText(after)).containsOnlyOnce("- [done] load the ledger");
    }

    @Test
    void whatIsPutBeforeAFoldedOpenerLeavesThePicturesOfTheHeadInPlace() {
        ImagePart picture = ImagePart.ofBytes("image/png", new byte[] {1});
        String text = ContextCompactor.MID_TURN_SUMMARY_HEADER + "summary";
        LlmMessage head = LlmMessage.builder().role("user").content(text).parts(List.of(TextPart.of(text), picture)).build();

        List<LlmMessage> sent = NativeLoopSession.withPreamble(new ArrayList<>(List.of(head)),
                LlmMessage.user("folded away"), "old plan\n", "files\n");

        assertThat(sent.get(0).getContent()).isEqualTo("files\n" + text);
        assertThat(sent.get(0).getParts()).hasSize(2).contains(picture);
    }
}
