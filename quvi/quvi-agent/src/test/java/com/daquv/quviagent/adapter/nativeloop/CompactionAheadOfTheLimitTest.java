package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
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
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a conversation close to its limit is summarized once, before the limit, and what the summary replaced is the
 * same in memory and in the store. How a request made by voice is answered, and the mark of the one in hand, outlive it. With the setting off nothing is summarized before the limit.
 *
 * Rule: AGH-I36
 */
@SpringBootTest
class CompactionAheadOfTheLimitTest {

    private static final String ADA = "person:ada";
    // 임계는 (4000 - 1000) × 0.8 = 2400, 미리 접기는 그 0.8 인 1920 부터다.
    private static final int CLOSE = 2_000;
    private static final int OVER = 2_500;

    @Autowired
    private SessionStore store;

    private final List<OrchestratorSession> sessions = new ArrayList<>();
    private FakeMcpServer mcp;

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
        if (mcp != null) {
            mcp.close();
        }
    }

    private OrchestratorSession open(ScriptedLlm llm, String conversation, String sessionName, boolean ahead,
                                     EventCollector events) throws Exception {
        mcp = mcp == null ? new FakeMcpServer() : mcp;
        LoopTuning tuning = new LoopTuning(0, 3, 5, 0.8, LoopGuard.DEFAULT, null, null, null, null, null, null, ahead);
        OrchestratorSession session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT.withTuning(() -> tuning),
                new Relay(), store).open(new OpenRequest(conversation, Optional.ofNullable(sessionName), TurnSetup.NONE,
                        Workspace.none(), new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(),
                        SandboxTier.TIER_0, ADA));
        session.events().subscribe(events);
        sessions.add(session);
        return session;
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, 4_000, 1_000));
    }

    private static void text(ScriptedLlm llm, String answer, int inputTokens) {
        llm.then(r -> ScriptedLlm.withUsage(LlmResponse.ofText(answer, "raw"), inputTokens));
    }

    private static void lookup(ScriptedLlm llm, String id, int inputTokens) {
        llm.then(r -> ScriptedLlm.withUsage(LlmResponse.ofToolCalls(
                List.of(ScriptedLlm.call(id, "lookup", Map.of("q", id))), null, "raw"), inputTokens));
    }

    private static List<LlmRequest> turnCalls(ScriptedLlm llm) {
        return llm.requests.stream().filter(r -> !ScriptedLlm.isSummary(r)).toList();
    }

    private static long summaries(ScriptedLlm llm) {
        return llm.requests.stream().filter(ScriptedLlm::isSummary).count();
    }

    private static List<String> texts(LlmRequest request) {
        return request.getMessages().stream().map(LlmMessage::getContent).toList();
    }

    @Test
    void aTurnThatEndsNearTheLimitLeavesTheNextOneASummaryAndTheStoreHasTheSame() throws Exception {
        String conversation = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        ScriptedLlm llm = llm();
        text(llm, "one", 100);
        text(llm, "two", 100);
        text(llm, "three", OVER);
        text(llm, "four", 100);
        EventCollector events = new EventCollector();
        OrchestratorSession session = open(llm, conversation, null, true, events);
        for (int turn = 1; turn <= 4; turn++) {
            session.say(new UserInput("question " + turn, ADA));
            events.awaitCompleted(turn);
        }

        List<String> sent = texts(turnCalls(llm).get(3));
        assertThat(sent.get(0)).startsWith(ContextCompactor.SUMMARY_HEAD).contains("question 1");
        assertThat(sent.subList(1, sent.size())).containsExactly(ContextCompactor.SUMMARY_ACK, "question 2", "two",
                "question 3", "three", "question 4");
        assertThat(summaries(llm)).isEqualTo(1);

        session.close();
        ScriptedLlm reopened = llm();
        text(reopened, "five", 100);
        EventCollector later = new EventCollector();
        open(reopened, conversation, session.orchestratorSessionId(), true, later).say(new UserInput("question 5", ADA));
        later.awaitCompleted(1);
        List<String> restored = texts(turnCalls(reopened).get(0));
        assertThat(restored.subList(0, sent.size())).isEqualTo(sent);
    }

    @Test
    void withinATurnTheSummaryMadeAheadReplacesOnlyWhatItCovered() throws Exception {
        ScriptedLlm llm = llm();
        llm.then(r -> LlmResponse.ofToolCalls(List.of(ScriptedLlm.call("load", "LoadTools",
                Map.of("names", List.of("lookup")))), null, "raw"));
        lookup(llm, "r1", 100);
        lookup(llm, "r2", 100);
        lookup(llm, "r3", CLOSE);
        lookup(llm, "r4", OVER);
        text(llm, "done", 100);
        EventCollector events = new EventCollector();
        OrchestratorSession session = open(llm, "conv-" + UUID.randomUUID().toString().substring(0, 8), null, true, events);
        session.say(new UserInput("go", ADA));
        events.awaitCompleted(1);

        List<LlmRequest> calls = turnCalls(llm);
        LlmRequest last = calls.get(calls.size() - 1);
        assertThat(texts(last).get(0)).startsWith(ContextCompactor.MID_TURN_SUMMARY_HEADER);
        assertThat(last.getMessages().stream().filter(m -> "tool".equals(m.getRole())).map(LlmMessage::getToolCallId))
                .containsExactly("r2", "r3", "r4");
        assertThat(summaries(llm)).isEqualTo(1);
    }

    @Test
    void howAVoiceRequestIsAnsweredAndTheMarkOfTheOneInHandOutliveASummary() throws Exception {
        String spoken = "Compare the shops\n\n[Asked by voice]\n\nsaid: compare them";
        ScriptedLlm llm = llm();
        text(llm, "one", 100);
        text(llm, "two", 100);
        text(llm, "three", OVER);
        // 앞 대화가 접힌 채 서는 턴이 도중에 또 접힌다.
        llm.then(r -> LlmResponse.ofToolCalls(List.of(ScriptedLlm.call("load", "LoadTools",
                Map.of("names", List.of("lookup")))), null, "raw"));
        lookup(llm, "r1", 100);
        lookup(llm, "r2", 100);
        lookup(llm, "r3", CLOSE);
        lookup(llm, "r4", OVER);
        text(llm, "done", 100);
        EventCollector events = new EventCollector();
        OrchestratorSession session = open(llm, "conv-" + UUID.randomUUID().toString().substring(0, 8), null, true, events);
        for (int turn = 1; turn <= 3; turn++) {
            session.say(new UserInput("question " + turn, ADA));
            events.awaitCompleted(turn);
        }
        session.say(new UserInput(spoken, ADA));
        events.awaitCompleted(4);

        List<LlmRequest> calls = turnCalls(llm);
        List<String> opened = texts(calls.get(3));
        assertThat(opened.get(0)).startsWith(ContextCompactor.SUMMARY_HEAD);
        assertThat(opened.get(opened.size() - 1)).as("the request in hand is never folded at the start").isEqualTo(spoken);
        assertThat(texts(calls.get(calls.size() - 1)).get(0)).startsWith(ContextCompactor.MID_TURN_SUMMARY_HEADER)
                .as("folded within its turn it stands word for word, as the last thing said").endsWith(spoken);
        assertThat(calls).allSatisfy(r -> assertThat(r.getSystemPrompt()).containsOnlyOnce(PromptParts.VOICE));
    }

    @Test
    void switchedOffNothingIsSummarizedBeforeTheLimit() throws Exception {
        ScriptedLlm llm = llm();
        text(llm, "one", CLOSE);
        text(llm, "two", OVER);
        EventCollector events = new EventCollector();
        OrchestratorSession session = open(llm, "conv-" + UUID.randomUUID().toString().substring(0, 8), null, false, events);
        session.say(new UserInput("question 1", ADA));
        events.awaitCompleted(1);
        session.say(new UserInput("question 2", ADA));
        events.awaitCompleted(2);
        session.close();

        assertThat(summaries(llm)).isZero();
    }
}
