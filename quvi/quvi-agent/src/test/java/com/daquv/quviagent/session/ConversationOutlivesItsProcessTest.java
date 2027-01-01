package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.claude.ClaudeAdapter;
import com.daquv.quviagent.adapter.claude.ClaudeLease;
import com.daquv.quviagent.adapter.claude.ClaudeSettings;
import com.daquv.quviagent.adapter.codex.CodexAdapter;
import com.daquv.quviagent.adapter.codex.CodexLease;
import com.daquv.quviagent.adapter.codex.CodexSettings;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * incident — 2026-12-28: the process a Claude Code conversation ran through ended in the middle of a turn, and every message after
 * that was refused ("사이드카 통로가 끊겼다") until the agent itself restarted, because the dead session stayed the conversation's. The
 * next message starts a new process on the orchestrator's own record, in Claude Code and in Codex.
 *
 * Rule: AGH-C10, AGH-C10d, AGH-C10g
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay",
        "quvi.agent.nativeloop.follow-ups=false"})
class ConversationOutlivesItsProcessTest {

    private static final List<Far> STARTED = new CopyOnWriteArrayList<>();
    private static final List<LeaseOutcome> GIVEN_BACK = new CopyOnWriteArrayList<>();
    /** The process ends once the turn has begun. */
    private static volatile boolean diesInTurn;
    /** The turn begins and says nothing more. */
    private static volatile boolean neverEnds;
    /** Claude Code has no record under the id it is asked to go on with. */
    private static volatile boolean recordMissing;

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(
                    new OnALease(new ClaudeAdapter(ClaudeSettings.DEFAULT, ClaudeFar::new, Clock.systemUTC(), name -> null),
                            new ClaudeLease.LongLivedToken("a-lease")),
                    new OnALease(new CodexAdapter(CodexSettings.DEFAULT, CodexFar::new, name -> null),
                            new CodexLease(Path.of("/tmp/codex-lease")))), "claude", a -> true);
        }
    }

    /** The real adapter, on a lease of the test's own. */
    private record OnALease(OrchestratorAdapter real, Lease lease) implements OrchestratorAdapter {

        @Override
        public String id() {
            return real.id();
        }

        @Override
        public boolean keepsOwnSessionId() {
            return real.keepsOwnSessionId();
        }

        @Override
        public Capabilities capabilities() {
            return real.capabilities();
        }

        @Override
        public OrchestratorSession open(OpenRequest r) {
            return real.open(new OpenRequest(r.sessionId(), r.orchestratorSessionId(), r.setup(), r.workspace(), r.servers(),
                    new CredentialSource() {
                        @Override
                        public Lease acquire(String owner, String sessionId) {
                            return lease;
                        }

                        @Override
                        public void release(Lease given, LeaseOutcome outcome) {
                            GIVEN_BACK.add(outcome);
                        }
                    }, r.tier(), r.owner(), r.universeId(), r.sessionTools(), r.reading()));
        }
    }

    /** The far end of the channel: answers every request at once. */
    private abstract static class Far implements SessionProcess {
        private static final String END = "\u0000end";
        private final BlockingQueue<String> stdout = new LinkedBlockingQueue<>();
        final List<JsonNode> asked = new CopyOnWriteArrayList<>();
        /** The orchestrator's id of its record: the one it is asked to go on with, or a new one. */
        String record = "record-" + UUID.randomUUID();
        volatile boolean ended;

        Far(ProcessSpec spec) {
            STARTED.add(this);
        }

        abstract void answer(JsonNode request);

        /** What the orchestrator was given as the record to go on with; empty when it was opened new. */
        abstract String resumed();

        void out(String line, Object... values) {
            stdout.add(line.formatted(values).replace('\'', '"'));
        }

        void dies() {
            ended = true;
            stdout.add(END);
        }

        @Override
        public void writeLine(String line) throws IOException {
            if (ended) {
                throw new IOException("the process is gone");
            }
            JsonNode request = JsonMappers.DEFAULT.readTree(line);
            asked.add(request);
            answer(request);
        }

        @Override
        public String readLine() throws IOException {
            try {
                String line = stdout.take();
                if (line.equals(END)) {
                    stdout.add(END);
                    return null;
                }
                return line;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        @Override
        public boolean waitForExit(Duration timeout) {
            return ended;
        }

        @Override
        public void destroy() {
            dies();
        }
    }

    private static final class ClaudeFar extends Far {
        private final String life = "life-" + UUID.randomUUID();
        private boolean numbered;
        private int seq;

        ClaudeFar(ProcessSpec spec) {
            super(spec);
        }

        private void event(String line, Object... values) {
            out(numbered ? line.substring(0, line.length() - 1) + ",'seq':" + ++seq + "}" : line, values);
        }

        @Override
        void answer(JsonNode r) {
            String id = r.path("id").asText();
            switch (r.path("op").asText()) {
                case "open" -> {
                    record = r.path("orchestratorSessionId").asText(record);
                    numbered = r.path("numbered").asBoolean();
                    out("{'type':'opened','id':'%s','orchestratorSessionId':'%s','attached':false,'state':'idle',"
                        + "'takesInstructions':true,'takesToolsOff':true" + (recordMissing ? ",'recordMissing':true" : "") + (numbered ? ",'life':'" + life + "'" : "") + "}", id, record);
                }
                case "say" -> {
                    out("{'type':'said','id':'%s','mode':'started'}", id);
                    event("{'type':'turn.started','turnId':'t1'}");
                    event("{'type':'item.completed','turnId':'t1','item':{'type':'userMessage','id':'u1','text':'%s','joined':false}}",
                            r.path("text").asText());
                    if (diesInTurn) {
                        dies();
                        return;
                    }
                    if (neverEnds) {
                        return;
                    }
                    event("{'type':'item.completed','turnId':'t1','item':{'type':'agentMessage','id':'m1','text':'an answer'}}");
                    event("{'type':'turn.completed','turnId':'t1','status':'completed'}");
                }
                default -> out("{'type':'refreshed','id':'%s'}", id);
            }
        }

        @Override
        String resumed() {
            return asked.get(0).path("orchestratorSessionId").asText();
        }
    }

    private static final class CodexFar extends Far {
        private static int turns;

        CodexFar(ProcessSpec spec) {
            super(spec);
        }

        @Override
        void answer(JsonNode r) {
            String id = r.path("id").asText();
            switch (r.path("method").asText()) {
                case "thread/start", "thread/resume" -> {
                    record = r.path("params").path("threadId").asText(record);
                    out("{'id':%s,'result':{'thread':{'id':'%s'},'model':'m'}}", id, record);
                }
                case "turn/start" -> {
                    String turn = "codex-turn-" + ++turns;
                    out("{'id':%s,'result':{'turn':{'id':'%s','status':'inProgress'}}}", id, turn);
                    out("{'method':'turn/started','params':{'threadId':'%s','turn':{'id':'%s'}}}", record, turn);
                    out("{'method':'item/completed','params':{'threadId':'%s','turnId':'%s','item':{'type':'userMessage','id':'u1',"
                            + "'content':[{'type':'text','text':'%s'}]}}}", record, turn, r.at("/params/input/0/text").asText());
                    if (diesInTurn) {
                        dies();
                        return;
                    }
                    out("{'method':'item/completed','params':{'threadId':'%s','turnId':'%s','item':{'type':'agentMessage','id':'m1',"
                            + "'text':'an answer'}}}", record, turn);
                    out("{'method':'turn/completed','params':{'threadId':'%s','turn':{'id':'%s','status':'completed'}}}", record, turn);
                }
                default -> {
                    if (r.has("id")) {
                        out("{'id':%s,'result':{}}", id);
                    }
                }
            }
        }

        @Override
        String resumed() {
            return asked.stream().filter(r -> "thread/resume".equals(r.path("method").asText())).findFirst()
                    .map(r -> r.at("/params/threadId").asText()).orElse("");
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void ada() {
        // The application is one for all tests here: what an earlier one left open would be let go in this one.
        sessions.letGoRested(Duration.ZERO);
        STARTED.clear();
        GIVEN_BACK.clear();
        diesInTurn = false;
        recordMissing = false;
        neverEnds = false;
        sessions.turnTakeover(false);
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
    }

    private static void waitFor(String what, BooleanSupplier met) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!met.getAsBoolean()) {
            assertThat(System.nanoTime()).as(what).isLessThan(deadline);
            Thread.sleep(10);
        }
    }

    private boolean recordedIdle(String id) {
        return store.lastTurn(id).filter(SessionStore.LastTurn::running).isEmpty();
    }

    private List<String> answers(String id) {
        return store.entries(id, "ada", null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.AgentMessage.class::isInstance).map(e -> ((Entry.AgentMessage) e).text()).toList();
    }

    private String aConversationWithOneAnswer(String orchestrator) throws InterruptedException {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, orchestrator).id();
        sessions.say(id, "ada", "first", null);
        waitFor("the first answer", () -> recordedIdle(id) && answers(id).size() == 1);
        return id;
    }

    private void assertTheNextMessageIsAnsweredByANewProcess(String id) throws InterruptedException {
        int before = STARTED.size();
        String record = STARTED.get(before - 1).record;
        assertThat(record).as("the record there is to go on with").isNotEmpty();

        assertThat(sessions.say(id, "ada", "go on", null).mode()).isEqualTo("started");

        waitFor("the answer after the process ended", () -> recordedIdle(id) && answers(id).size() == 2);
        assertThat(STARTED).as("a new process").hasSizeGreaterThan(before);
        assertThat(STARTED.get(before).resumed()).as("the orchestrator goes on with its own record").isEqualTo(record);
        assertThat(GIVEN_BACK).as("the dead session gives its lease back once").containsExactly(LeaseOutcome.DONE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void theMessageAfterATurnTheProcessDiedInIsAnswered(String orchestrator) throws Exception {
        String id = aConversationWithOneAnswer(orchestrator);
        diesInTurn = true;
        sessions.say(id, "ada", "build it", null);
        waitFor("the failed turn's end", () -> recordedIdle(id));
        diesInTurn = false;

        assertTheNextMessageIsAnsweredByANewProcess(id);
    }

    @Test
    void theMessageAfterAnotherAgentTookTheChannelInATurnIsAnswered() throws Exception {
        String id = aConversationWithOneAnswer("claude");
        neverEnds = true;
        sessions.say(id, "ada", "build it", null);
        waitFor("the turn runs", () -> sessions.turnRunning(id));
        STARTED.get(0).out("{'type':'detached','reason':'replaced'}");
        STARTED.get(0).dies();
        waitFor("the turn no longer runs here", () -> !sessions.turnRunning(id));
        neverEnds = false;

        assertTheNextMessageIsAnsweredByANewProcess(id);
    }

    @Test
    void theNextProcessIsToldUpToWhereTheRecordGoes_whenTurnsAreReadByNumber() throws Exception {
        sessions.turnTakeover(true);
        String id = aConversationWithOneAnswer("claude");
        ClaudeFar first = (ClaudeFar) STARTED.get(0);
        JsonNode opened = first.asked.get(0);
        assertThat(opened.path("numbered").asBoolean()).isTrue();
        assertThat(opened.has("afterSeq")).as("nothing is written down yet").isFalse();
        waitFor("the end is confirmed", () -> first.asked.stream()
                .anyMatch(r -> "ack".equals(r.path("op").asText()) && r.path("seq").asLong() == 4));

        diesInTurn = true;
        sessions.say(id, "ada", "build it", null);
        waitFor("the failed turn's end", () -> recordedIdle(id));
        diesInTurn = false;
        assertTheNextMessageIsAnsweredByANewProcess(id);

        JsonNode next = STARTED.get(1).asked.get(0);
        assertThat(next.path("life").asText()).isEqualTo(first.life);
        assertThat(next.path("afterSeq").asLong()).as("the turn's start and the person's words are written, its end was never told")
                .isEqualTo(6);
        assertThat(next.path("ownerEpoch").asLong()).isGreaterThan(opened.path("ownerEpoch").asLong());
    }

    @Test
    void nothingIsAskedByNumber_whenTheSettingIsOff() throws Exception {
        aConversationWithOneAnswer("claude");
        assertThat(STARTED.get(0).asked).noneMatch(r -> r.has("numbered") || r.has("ownerEpoch") || "ack".equals(r.path("op").asText()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void theMessageAfterTheProcessDiedBetweenTurnsIsAnswered(String orchestrator) throws Exception {
        String id = aConversationWithOneAnswer(orchestrator);
        STARTED.get(STARTED.size() - 1).dies();
        Thread.sleep(200);

        assertTheNextMessageIsAnsweredByANewProcess(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void anAnswerToAQuestionTheDeadProcessHeldIsRefusedAsNoLongerWaiting(String orchestrator) throws Exception {
        String id = aConversationWithOneAnswer(orchestrator);
        STARTED.get(STARTED.size() - 1).dies();
        Thread.sleep(200);

        assertThatThrownBy(() -> sessions.answer(id, "ada", "q1", Answer.ofText("yes")))
                .isInstanceOfSatisfying(SessionService.Rejected.class, e -> assertThat(e.code()).isEqualTo("question.notFound"));
    }

    // 2026-12-29: "No conversation found with session ID" at every turn of a conversation whose stored id had no record.
    @Test
    void theNextProcessIsGivenTheConversationSoFar_whenClaudeSaysItsRecordIsMissing() throws Exception {
        String id = aConversationWithOneAnswer("claude");
        STARTED.get(0).dies();
        Thread.sleep(200);
        recordMissing = true;

        sessions.say(id, "ada", "go on", null);

        waitFor("the answer on the new record", () -> recordedIdle(id) && answers(id).size() == 2);
        assertThat(STARTED.get(1).asked).filteredOn(r -> "say".equals(r.path("op").asText())).singleElement()
                .satisfies(r -> assertThat(r.path("text").asText()).contains("[person]\nfirst", "an answer").endsWith("\n\ngo on"));
    }

    /**
     * incident — 2026-12-30: 86 open conversations each held a docker and an ssh process, 0.7 GB of the agent's 4 GB, for as long as the
     * agent ran; the kernel killed the agent and with it every running turn.
     */
    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void aConversationThatRestsLetsItsProcessGoAndTheNextMessageGoesOnWithTheRecord(String orchestrator) throws Exception {
        String id = aConversationWithOneAnswer(orchestrator);
        Far first = STARTED.get(STARTED.size() - 1);

        sessions.letGoRested(Duration.ofMinutes(10));
        assertThat(first.ended).as("it has not rested long enough").isFalse();

        sessions.letGoRested(Duration.ZERO);

        assertThat(first.ended).as("the process is gone").isTrue();
        assertThat(first.asked).as("the session in the sandbox is left, not closed").noneMatch(r -> "close".equals(r.path("op").asText()));
        assertTheNextMessageIsAnsweredByANewProcess(id);
    }

    @Test
    void aConversationWithWorkOfItsOwnRunningKeepsItsProcess() throws Exception {
        String id = aConversationWithOneAnswer("claude");
        ClaudeFar far = (ClaudeFar) STARTED.get(0);
        far.event("{'type':'background','tasks':1}");
        waitFor("the work is known", () -> sessions.backgroundWorkRuns(id));

        sessions.letGoRested(Duration.ZERO);
        assertThat(far.ended).isFalse();

        far.event("{'type':'background','tasks':0}");
        waitFor("the work is over", () -> !sessions.backgroundWorkRuns(id));
        sessions.letGoRested(Duration.ZERO);
        assertThat(far.ended).isTrue();
    }

    @Test
    void aRunningTurnKeepsItsProcess() throws Exception {
        neverEnds = true;
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        sessions.say(id, "ada", "first", null);
        waitFor("the turn runs", () -> sessions.turnRunning(id));

        sessions.letGoRested(Duration.ZERO);

        assertThat(STARTED.get(0).ended).isFalse();
        assertThat(sessions.turnRunning(id)).isTrue();
        STARTED.get(0).dies();
    }
}
