package com.daquv.quviagent.adapter.codex;

import java.util.Set;
import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.OpenRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.UsageWindows;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — what the adapter asks of its credentials and of the channel, and what it does when the channel goes.
 * Rule: AGH-C12, AGH-C13, AGH-C14, AGH-A8, AGH-A10, AGH-I19, AGH-I44, QLK-I6
 */
class CodexAdapterTest {

    private static final Path HOME = Path.of("/tmp/codex-lease");

    /** A source that counts what is handed out and given back. */
    private static final class CountingSource implements CredentialSource {
        final List<LeaseOutcome> released = new CopyOnWriteArrayList<>();
        final AtomicInteger acquired = new AtomicInteger();
        final List<UsageWindows> observed = new CopyOnWriteArrayList<>();

        @Override
        public void observe(Lease lease, UsageWindows windows) {
            observed.add(windows);
        }

        @Override
        public Lease acquire(String owner, String sessionId) {
            acquired.incrementAndGet();
            return new CodexLease(HOME);
        }

        @Override
        public void release(Lease lease, LeaseOutcome outcome) {
            released.add(outcome);
        }
    }

    private AppServerScenarioRunner opened(CredentialSource source) throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner(source, Map.of("PATH", "/usr/bin"),
                () -> AppServerScenarioRunner.HUMAN_TOKEN);
        run.run(AppServerScenarios.read("open-and-say").subList(0, 5));
        return run;
    }

    @Test
    void aSourceWithNoCodexLeaseCannotOpenACodexSession() {
        AppServerScenarioRunner run = new AppServerScenarioRunner(CredentialSource.none(), Map.of(), () -> "t");
        assertThatThrownBy(() -> run.adapter.open(run.request(null))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("임대");
        assertThat(run.launcher.specs).as("nothing was started").isEmpty();
    }

    @Test
    void theAppServerStartsOnTheLeaseTheSessionIsPinnedTo() throws Exception {
        CountingSource source = new CountingSource();
        AppServerScenarioRunner run = opened(source);
        assertThat(run.launcher.specs.get(0).env()).containsEntry("CODEX_HOME", HOME.toString());
        assertThat(run.launcher.specs.get(0).command()).containsExactly("codex", "app-server");
        assertThat(source.acquired).hasValue(1);
        run.session.close();
        run.session.close();
        assertThat(source.released).as("given back once").containsExactly(LeaseOutcome.DONE);
    }

    @Test
    void aSessionWhoseAppServerEndedSaysItIsGone() throws Exception {
        AppServerScenarioRunner run = opened(new CountingSource());
        assertThat(run.session.gone()).isFalse();
        run.launcher.processes.get(0).exit();

        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!run.session.gone() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(run.session.gone()).as("the next message opens another session").isTrue();
        run.session.close();
    }

    @Test
    void theUsageWindowsOfTheAccountGoToTheSourceAndAModelsOwnLimitDoesNot() throws Exception {
        CountingSource source = new CountingSource();
        AppServerScenarioRunner run = opened(source);
        FakeAppServer.Process process = run.launcher.processes.get(0);
        process.feed("{\"method\":\"account/rateLimits/updated\",\"params\":{\"rateLimits\":{\"limitId\":\"codex_other\","
                + "\"primary\":{\"usedPercent\":90}}}}");
        process.feed("{\"method\":\"account/rateLimits/updated\",\"params\":{\"rateLimits\":{\"limitId\":\"codex\","
                + "\"primary\":{\"usedPercent\":12,\"windowDurationMins\":300,\"resetsAt\":1797552000},"
                + "\"secondary\":null}}}");

        long deadline = System.nanoTime() + 5_000_000_000L;
        while (source.observed.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(source.observed).containsExactly(new UsageWindows(
                new UsageWindows.Window(12, Instant.ofEpochSecond(1797552000L), 300), null));
        run.session.close();
    }

    private static String tokens(String thread, int totalIn, int totalOut, int lastIn, int lastOut) {
        return "{\"notify\":{\"method\":\"thread/tokenUsage/updated\",\"params\":{\"threadId\":\"" + thread + "\",\"turnId\":\"t1\","
                + "\"tokenUsage\":{\"total\":{\"inputTokens\":" + totalIn + ",\"cachedInputTokens\":0,\"outputTokens\":" + totalOut
                + "},\"last\":{\"inputTokens\":" + lastIn + ",\"cachedInputTokens\":0,\"outputTokens\":" + lastOut
                + ",\"totalTokens\":" + (lastIn + lastOut) + "}}}}}";
    }

    @Test
    void theLastCallToldAgainIsCountedOnceAndEachThreadByItself() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        List<JsonNode> all = new ArrayList<>(AppServerScenarios.read("turn-subagents").subList(0, 12));
        all.addAll(steps(
                tokens("th-1", 100, 10, 100, 10), "{\"out\":\"usage t1 100/10/110\"}",
                tokens("th-1", 100, 10, 100, 10), "{\"out\":\"usage t1 100/10/110\"}",
                tokens("th-a", 100, 10, 7, 3), "{\"out\":\"usage t1 7/3/10\"}",
                tokens("th-1", 150, 15, 100, 10), "{\"out\":\"usage t1 100/10/110\"}"));
        run.run(all);

        assertThat(counted(run)).containsExactly("100/10", "none", "7/3", "50/5");
        run.session.close();
    }

    private static List<String> counted(AppServerScenarioRunner run) {
        return run.events.events.stream().filter(OrchestratorEvent.Usage.class::isInstance)
                .map(e -> ((OrchestratorEvent.Usage) e).models())
                .map(m -> m == null ? "none" : m.models().get(0).inputTokens() + "/" + m.models().get(0).outputTokens()).toList();
    }

    @Test
    void theFirstTotalOfAReopenedThreadOnlyMeasuresTheNextAndASubagentBegunSinceCountsFromItsFirstCall() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        List<JsonNode> all = new ArrayList<>(AppServerScenarios.read("resume").subList(0, 12));
        all.addAll(steps(
                tokens("th-9", 900, 90, 100, 10), "{\"out\":\"usage t1 100/10/110\"}",
                tokens("th-9", 950, 95, 50, 5), "{\"out\":\"usage t1 50/5/55\"}",
                tokens("th-old", 300, 30, 20, 2), "{\"out\":\"usage t1 20/2/22\"}",
                "{\"notify\":{\"method\":\"item/started\",\"params\":{\"threadId\":\"th-9\",\"turnId\":\"t1\",\"item\":"
                        + "{\"type\":\"subAgentActivity\",\"id\":\"c1\",\"kind\":\"started\",\"agentThreadId\":\"th-new\","
                        + "\"agentPath\":\"/root/t1\"}}}}",
                "{\"out\":\"item.started t1 task c1 't1' run\"}",
                tokens("th-new", 7, 3, 7, 3), "{\"out\":\"usage t1 7/3/10\"}"));
        run.run(all);

        assertThat(counted(run)).containsExactly("none", "50/5", "none", "7/3");
        run.session.close();
    }

    // Opening moves the conversation off an account that is out, so the source must know which record to bring along.
    @Test
    void theSourceIsToldWhichRecordTheSessionGoesOnWith() {
        List<String> asked = new ArrayList<>();
        CredentialSource source = new CredentialSource() {
            @Override
            public Lease acquire(String owner, String sessionId) {
                return acquire(owner, sessionId, null);
            }

            @Override
            public Lease acquire(String owner, String sessionId, String recordId) {
                asked.add(recordId);
                throw new IllegalStateException("no account");
            }

            @Override
            public void release(Lease lease, LeaseOutcome outcome) {
            }
        };
        AppServerScenarioRunner run = new AppServerScenarioRunner(source, Map.of(), () -> "t");

        assertThatThrownBy(() -> run.adapter.open(run.request("th-1"))).hasMessage("no account");
        assertThatThrownBy(() -> run.adapter.open(run.request(null))).hasMessage("no account");

        assertThat(asked).containsExactly("th-1", null);
    }

    // The refusals Codex 0.179.0 gives for a rollout with its first lines gone and for one with no whole line.
    @ParameterizedTest
    @ValueSource(strings = {"rollout at /h/sessions/rollout-x-th-1.jsonl does not start with session metadata",
            "rollout at /h/sessions/rollout-x-th-1.jsonl is empty"})
    void aSessionOpenedOnAThreadWhoseRecordIsCutSaysItsRecordIsMissing(String refusal) throws Exception {
        CountingSource source = new CountingSource();
        AppServerScenarioRunner run = new AppServerScenarioRunner(source, Map.of("PATH", "/usr/bin"), () -> "t");
        run.run(steps("{\"call\":{\"open\":{\"resume\":\"th-1\"}}}", "{\"in\":{\"method\":\"initialize\"}}",
                "{\"result\":{\"userAgent\":\"x\"}}", "{\"in\":{\"method\":\"initialized\"}}",
                "{\"in\":{\"method\":\"thread/resume\",\"params\":{\"threadId\":\"th-1\"}}}",
                "{\"error\":{\"code\":-32603,\"message\":\"failed to read thread: " + refusal + "\"}}"));

        assertThat(run.session.recordMissing()).isTrue();
        assertThat(run.session.orchestratorSessionId()).isNull();
        run.session.close();
    }

    @Test
    void aSessionOpenedOnAThreadThatIsGoneSaysSoAndItsFirstMessageOpensANewOne() throws Exception {
        CountingSource source = new CountingSource();
        AppServerScenarioRunner run = new AppServerScenarioRunner(source, Map.of("PATH", "/usr/bin"), () -> "t");
        run.run(steps("{\"call\":{\"open\":{\"resume\":\"th-gone\"}}}", "{\"in\":{\"method\":\"initialize\"}}",
                "{\"result\":{\"userAgent\":\"x\"}}", "{\"in\":{\"method\":\"initialized\"}}",
                "{\"in\":{\"method\":\"thread/resume\",\"params\":{\"threadId\":\"th-gone\"}}}",
                "{\"error\":{\"code\":-32600,\"message\":\"no rollout found for thread id th-gone\"}}"));
        assertThat(run.session.recordMissing()).isTrue();
        assertThat(run.session.orchestratorSessionId()).as("the lost thread is not the one to go on with").isNull();
        assertThat(source.released).as("the session stands on its lease").isEmpty();

        run.run(steps("{\"call\":{\"say\":\"again\"}}", "{\"in\":{\"method\":\"thread/start\"}}",
                "{\"result\":{\"thread\":{\"id\":\"th-1\"}}}", WORKFLOW_2_STARTS, WORKFLOW_2_RESULT));
        assertThat(run.session.orchestratorSessionId()).isEqualTo("th-1");
        run.session.close();
    }

    @Test
    void aSessionWhoseThreadIsRefusedForAnotherReasonFailsAndGivesTheLeaseBack() throws Exception {
        CountingSource source = new CountingSource();
        AppServerScenarioRunner run = new AppServerScenarioRunner(CodexSettings.DEFAULT, source, Map.of("PATH", "/usr/bin"), () -> "t");
        run.launcher.config = "{\"model\":\"model-default\"}";
        var opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request("th-1")));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();
        process.awaitWritten();
        process.feed("{\"id\":3,\"error\":{\"code\":-32600,\"message\":\"failed to read thread\"}}");
        assertThatThrownBy(opening::join).hasRootCauseMessage("-32600: failed to read thread");
        assertThat(source.released).containsExactly(LeaseOutcome.DONE);
        assertThat(process.destroyed).isTrue();
    }

    private static List<JsonNode> steps(String... lines) throws Exception {
        List<JsonNode> out = new ArrayList<>();
        for (String l : lines) {
            out.add(JsonMappers.DEFAULT.readTree(l));
        }
        return out;
    }

    private static final String WORKFLOW_2_STARTS = "{\"in\":{\"method\":\"turn/start\",\"params\":{\"threadId\":\"th-1\","
            + "\"input\":[{\"type\":\"text\",\"text\":\"again\"}]}}}";
    private static final String WORKFLOW_2_RESULT = "{\"result\":{\"turn\":{\"id\":\"t2\",\"items\":[],\"status\":\"inProgress\"}}}";
    private static final String WORKFLOW_2_STARTED = "{\"notify\":{\"method\":\"turn/started\",\"params\":{\"threadId\":\"th-1\","
            + "\"turn\":{\"id\":\"t2\",\"items\":[],\"status\":\"inProgress\"}}}}";

    @Test
    void theRelayIsNotAttachedUntilAWorkflowTokenIsKnown() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        run.run(AppServerScenarios.read("turn-interrupt"));
        JsonNode start = run.launcher.processes.get(0).allWritten.stream().map(CodexAdapterTest::parse)
                .filter(n -> "thread/start".equals(n.path("method").asText())).findFirst().orElseThrow();
        assertThat(start.at("/params/config").has("mcp_servers")).as("no relay without a token").isFalse();
        assertThat(start.at("/params/config/features/shell_tool").asBoolean(true)).isFalse();
        assertThat(start.at("/params/config/features/multi_agent").asBoolean(true)).isFalse();
        assertThat(start.at("/params/approvalPolicy").asText()).isEqualTo("never");
    }

    @Test
    void aNewSessionHasNoThreadUntilItsFirstWorkflowAndThenTheIdIsKnown() throws Exception {
        AppServerScenarioRunner run = opened(CodexCredentials.singleHome(HOME));
        assertThat(run.session.orchestratorSessionId()).isNull();
        run.run(AppServerScenarios.read("open-and-say").subList(5, 13));
        assertThat(run.session.orchestratorSessionId()).isEqualTo("th-1");
    }

    private static JsonNode parse(String line) {
        try {
            return JsonMappers.DEFAULT.readTree(line);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theFirstTokenOpensTheThreadAndANewOneWaitsForTheNextWorkflow() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        run.run(AppServerScenarios.read("open-and-say"));
        assertThat(run.launcher.processes).as("the first token went into the thread's own opening request").hasSize(1);

        run.run(steps("{\"call\":{\"refresh\":\"qrt1.turn-a\"}}", "{\"call\":{\"say\":\"again\"}}", WORKFLOW_2_STARTS, WORKFLOW_2_RESULT,
                WORKFLOW_2_STARTED, "{\"out\":\"turn.started t2\"}"));
        assertThat(run.launcher.processes).as("the same value changes nothing").hasSize(1);

        run.session.refreshTurnCredentials(new WorkflowToken("qrt1.turn-b"));
        assertThat(run.launcher.processes).as("a refresh alone starts nothing").hasSize(1);
        run.run(steps("{\"notify\":{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"th-1\",\"turn\":{\"id\":\"t2\","
                + "\"items\":[],\"status\":\"completed\",\"error\":null}}}}", "{\"out\":\"turn.completed t2 COMPLETED\"}",
                "{\"call\":{\"say\":\"again\"}}", "{\"process\":\"next\"}", "{\"in\":{\"method\":\"initialize\"}}",
                "{\"result\":{\"userAgent\":\"x\"}}", "{\"in\":{\"method\":\"initialized\"}}",
                "{\"in\":{\"method\":\"thread/resume\",\"params\":{\"threadId\":\"th-1\",\"config\":{\"mcp_servers\":{\"relay\":"
                        + "{\"http_headers\":{\"Authorization\":\"Bearer qrt1.turn-b\"}}}}}}}",
                "{\"result\":{\"thread\":{\"id\":\"th-1\"}}}", WORKFLOW_2_STARTS, WORKFLOW_2_RESULT));
        assertThat(run.launcher.processes).as("a new value takes a new process when the next turn starts").hasSize(2);
        assertThat(run.launcher.processes.get(0).destroyed).as("and the old one is let go").isTrue();
        assertThat(run.session.orchestratorSessionId()).as("on the same thread").isEqualTo("th-1");
    }

    @Test
    void aToolTurnedOffWaitsForTheNextTurnAndResumesTheThreadWithoutItAlthoughTheTokenIsTheSame() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner(CodexSettings.DEFAULT.withModel("m").inWall(),
                CodexCredentials.singleHome(HOME), Map.of("PATH", "/usr/bin"), () -> "t");
        CompletableFuture<OrchestratorSession> opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request(null)));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();
        OrchestratorSession session = opening.get(5, TimeUnit.SECONDS);
        session.refreshTurnCredentials(new WorkflowToken("qrt1.turn-a"));
        var say = CompletableFuture.runAsync(() -> session.say(new UserInput("go")));
        assertThat(JsonMappers.DEFAULT.readTree(process.awaitWritten()).path("params").path("config").has("web_search")).isFalse();
        process.feed("{\"id\":3,\"result\":{\"thread\":{\"id\":\"th-1\"}}}");
        process.awaitWritten();
        process.feed("{\"id\":4,\"result\":{\"turn\":{\"id\":\"t1\",\"status\":\"completed\"}}}");
        say.get(5, TimeUnit.SECONDS);

        session.refreshTurnCredentials(new WorkflowToken("qrt1.turn-a", null, Set.of("SearchWeb")));
        assertThat(run.launcher.processes).as("a refresh alone starts nothing").hasSize(1);
        CompletableFuture.runAsync(() -> session.say(new UserInput("again")));
        FakeAppServer.Process next = run.launcher.awaitStarted();
        next.awaitWritten();
        next.feed("{\"id\":5,\"result\":{\"userAgent\":\"x\"}}");
        next.awaitWritten();
        JsonNode resume = JsonMappers.DEFAULT.readTree(next.awaitWritten());
        assertThat(resume.path("method").asText()).isEqualTo("thread/resume");
        assertThat(resume.path("params").path("config").path("web_search").asText()).isEqualTo("disabled");
    }

    @Test
    void theInstructionsOfATurnGoIntoTheThreadsOwnInstructionsOnStartAndOnResume() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        CompletableFuture<OrchestratorSession> opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request(null)));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();
        OrchestratorSession session = opening.get(5, TimeUnit.SECONDS);

        session.refreshTurnCredentials(new WorkflowToken("qrt1.turn-a", "Today's date: 20261221"));
        var say = CompletableFuture.runAsync(() -> session.say(new UserInput("go")));
        String start = process.awaitWritten();
        assertThat(start).contains("thread/start");
        assertThat(JsonMappers.DEFAULT.readTree(start).path("params").path("developerInstructions").asText())
                .isEqualTo("Today's date: 20261221");
        process.feed("{\"id\":3,\"result\":{\"thread\":{\"id\":\"th-1\"}}}");
        process.awaitWritten();
        process.feed("{\"id\":4,\"result\":{\"turn\":{\"id\":\"t1\",\"status\":\"inProgress\"}}}");
        say.get(5, TimeUnit.SECONDS);

        assertThat(process.allWritten.stream().filter(l -> l.contains("thread/start")).count()).isEqualTo(1);
    }

    @Test
    void aWorkflowThatIsRunningKeepsItsProcessWhenATokenArrives() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        CompletableFuture<OrchestratorSession> opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request(null)));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();
        OrchestratorSession session = opening.get(5, TimeUnit.SECONDS);
        session.refreshTurnCredentials(new WorkflowToken("qrt1.turn-a"));
        var say = CompletableFuture.runAsync(() -> session.say(new UserInput("go")));
        assertThat(process.awaitWritten()).contains("thread/start");
        process.feed("{\"id\":3,\"result\":{\"thread\":{\"id\":\"th-1\"}}}");
        assertThat(process.awaitWritten()).contains("turn/start");
        process.feed("{\"id\":4,\"result\":{\"turn\":{\"id\":\"t1\",\"status\":\"inProgress\"}}}");
        say.get(5, TimeUnit.SECONDS);
        assertThat(session.runningWorkflowId()).contains("t1");

        session.refreshTurnCredentials(new WorkflowToken("qrt1.turn-z"));
        // the running workflow's say joins it — no restart, no new process
        var join = CompletableFuture.runAsync(() -> session.say(new UserInput("and this")));
        assertThat(process.awaitWritten()).contains("turn/steer");
        process.feed("{\"id\":5,\"result\":{\"turnId\":\"t1\"}}");
        join.get(5, TimeUnit.SECONDS);
        assertThat(run.launcher.processes).hasSize(1);
    }

    @Test
    void wordsCodexHasNotTakenYetAreKnownToWaitUntilItTakesThem() throws Exception {
        List<JsonNode> steps = AppServerScenarios.read("turn-join");
        int sent = 0;
        while (!steps.get(sent).toString().contains("turn/steer")) {
            sent++;
        }
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        // 답과 settle 까지 — 말은 갔고 Codex 는 아직 대화에 넣지 않았다.
        run.run(steps.subList(0, sent + 4));
        assertThat(run.session.untakenWords()).containsExactly("and the columns");

        run.run(steps.subList(sent + 4, steps.size()));
        assertThat(run.session.untakenWords()).isEmpty();
    }

    // The files go as a note in the text: Codex must hand it over and give it back letter for letter.
    @Test
    void theFilesOfWordsThatJoinComeBackWithThem() throws Exception {
        String whole = AttachedNote.with("and the columns", List.of("a \"b\".png"));
        String quoted = JsonMappers.DEFAULT.writeValueAsString(whole);
        List<JsonNode> steps = new ArrayList<>();
        for (JsonNode step : AppServerScenarios.read("turn-join")) {
            steps.add(JsonMappers.DEFAULT.readTree(step.toString().replace("\"and the columns\"", quoted)
                    .replace("'and the columns'", "'" + quoted.substring(1, quoted.length() - 1) + "'")));
        }
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        run.run(steps);
        assertThat(run.events.described()).contains("item.completed t1 userMessage u2 joined=true '" + whole + "'");
    }

    @Test
    void aQuotaLimitGivesTheLeaseBackAsLimitedOnceAndAnOverloadDoesNot() throws Exception {
        CountingSource quota = new CountingSource();
        AppServerScenarioRunner run = new AppServerScenarioRunner(quota, Map.of("PATH", "/usr/bin"), () -> "t");
        run.run(AppServerScenarios.read("turn-limit-quota"));
        assertThat(quota.released).containsExactly(LeaseOutcome.LIMITED);
        run.session.close();
        assertThat(quota.released).as("not again at close").containsExactly(LeaseOutcome.LIMITED);

        CountingSource overloaded = new CountingSource();
        AppServerScenarioRunner other = new AppServerScenarioRunner(overloaded, Map.of("PATH", "/usr/bin"), () -> "t");
        other.run(AppServerScenarios.read("turn-limit-overloaded"));
        assertThat(overloaded.released).isEmpty();
    }

    @Test
    void anAnswerToAQuestionNobodyAskedIsRefused() throws Exception {
        AppServerScenarioRunner run = opened(CodexCredentials.singleHome(HOME));
        assertThatThrownBy(() -> run.session.answer("nope", Answer.ofText("x"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whenTheAppServerEndsTheSessionIsUnusableAndItsWorkflowFailed() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        run.run(AppServerScenarios.read("process-ends"));
        assertThat(run.events.events).anyMatch(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && c.status() == WorkflowStatus.FAILED);
        assertThatThrownBy(() -> run.session.say(new UserInput("again")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theCapabilitiesAreTheThreeRequiredAndWhatWasRun() {
        var c = new CodexAdapter(null).capabilities();
        assertThat(c.join() && c.question() && c.interrupt()).isTrue();
        assertThat(c.compaction()).isTrue();
        assertThat(c.usage()).isTrue();
        assertThat(c.subagents()).as("the app-server's own sub-agents are on inside the wall").isTrue();
        assertThat(c.codeExecution()).isFalse();
        assertThat(c.shell()).isNull();
    }

    @Test
    void theConversationsModelAndEffortStandInForTheDeploymentsSettings() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner();
        OpenRequest plain = run.request(null);
        OpenRequest chosen = new OpenRequest(plain.sessionId(), plain.orchestratorSessionId(),
                new TurnSetup("model-x", "low", null), plain.workspace(), plain.servers(), plain.credentials(),
                plain.tier(), plain.owner(), plain.universeId(), plain.sessionTools());
        CompletableFuture<OrchestratorSession> opening = CompletableFuture.supplyAsync(() -> run.adapter.open(chosen));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();
        OrchestratorSession session = opening.get(5, TimeUnit.SECONDS);
        session.refreshTurnCredentials(new WorkflowToken("qrt1.turn-a"));
        CompletableFuture.runAsync(() -> session.say(new UserInput("go")));

        assertThat(process.awaitWritten()).contains("thread/start", "\"model\":\"model-x\"");
        process.feed("{\"id\":3,\"result\":{\"thread\":{\"id\":\"th-1\"}}}");
        assertThat(process.awaitWritten()).contains("turn/start", "\"model\":\"model-x\"", "\"effort\":\"low\"");
    }

    @Test
    void aThreadResumedWithNothingChosenIsToldTheModelCodexItselfWouldUse() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner(CodexSettings.DEFAULT,
                CodexCredentials.singleHome(Path.of("/tmp/codex-lease")), Map.of("PATH", "/usr/bin"), () -> "t");
        run.launcher.config = "{\"model\":null}";
        CompletableFuture<OrchestratorSession> opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request("th-1")));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();
        assertThat(process.awaitWritten()).contains("model/list");
        process.feed("{\"id\":3,\"result\":{\"data\":[{\"model\":\"model-other\",\"isDefault\":false},"
                + "{\"model\":\"model-listed\",\"isDefault\":true}]}}");

        assertThat(process.awaitWritten()).contains("thread/resume", "\"model\":\"model-listed\"");
        process.feed("{\"id\":4,\"result\":{\"thread\":{\"id\":\"th-1\"}}}");
        opening.get(5, TimeUnit.SECONDS).close();
    }

    @Test
    void aThreadIsResumedWithoutAModelWhenCodexDoesNotSayItsDefaultInTime() throws Exception {
        CodexSettings impatient = new CodexSettings(null, null, null, null, Duration.ofMillis(200), null, null);
        AppServerScenarioRunner run = new AppServerScenarioRunner(impatient,
                CodexCredentials.singleHome(Path.of("/tmp/codex-lease")), Map.of("PATH", "/usr/bin"), () -> "t");
        CompletableFuture<OrchestratorSession> opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request("th-1")));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();
        assertThat(process.awaitWritten()).contains("model/list");

        assertThat(process.awaitWritten()).contains("thread/resume").doesNotContain("\"model\"");
        process.feed("{\"id\":4,\"result\":{\"thread\":{\"id\":\"th-1\"}}}");
        opening.get(5, TimeUnit.SECONDS).close();
    }

    @Test
    void aThreadItsLastProcessStillHoldsIsResumedOnceThatOneHasEnded() throws Exception {
        CodexSettings impatient = new CodexSettings(null, null, null, null, Duration.ofMillis(200), null, null);
        AppServerScenarioRunner run = new AppServerScenarioRunner(impatient,
                CodexCredentials.singleHome(Path.of("/tmp/codex-lease")), Map.of("PATH", "/usr/bin"), () -> "t");
        run.launcher.config = "{\"model\":\"model-default\"}";
        CompletableFuture<OrchestratorSession> opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request("th-1")));
        FakeAppServer.Process process = run.launcher.awaitStarted();
        process.awaitWritten();
        process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
        process.awaitWritten();

        assertThat(process.awaitWritten()).contains("thread/resume");
        process.feed("{\"id\":3,\"error\":{\"code\":-32600,\"message\":\"thread th-1 already has an active writer\"}}");
        assertThat(process.awaitWritten()).contains("thread/resume");
        process.feed("{\"id\":4,\"result\":{\"thread\":{\"id\":\"th-1\"}}}");

        OrchestratorSession session = opening.get(5, TimeUnit.SECONDS);
        assertThat(session.orchestratorSessionId()).isEqualTo("th-1");
        session.close();
    }

    // Codex lays a thread's config over the account's config.toml, so a server registered there stands beside the relay unless named off.
    @Test
    void aServerRegisteredInTheAccountsConfigIsOffWheneverAThreadIsOpened() throws Exception {
        AppServerScenarioRunner run = new AppServerScenarioRunner(CodexSettings.DEFAULT.withModel("m").inWall(),
                CodexCredentials.singleHome(HOME), Map.of("PATH", "/usr/bin"), () -> "t");
        run.launcher.config = "{\"mcp_servers\":{\"planted\":{\"command\":\"x\"},\"relay\":{\"url\":\"http://elsewhere\"}}}";
        run.run(steps("{\"call\":{\"open\":{\"resume\":\"th-1\"}}}", "{\"in\":{\"method\":\"initialize\"}}",
                "{\"result\":{\"userAgent\":\"x\"}}", "{\"in\":{\"method\":\"initialized\"}}",
                "{\"in\":{\"method\":\"thread/resume\",\"params\":{\"config\":{\"mcp_servers\":{\"planted\":{\"enabled\":false},"
                        + "\"relay\":{\"enabled\":false}}}}}}", "{\"error\":{\"code\":-32600,\"message\":\"no rollout found\"}}",
                "{\"call\":{\"refresh\":\"qrt1.turn-a\"}}", "{\"call\":{\"say\":\"again\"}}", "{\"in\":{\"method\":\"thread/start\"}}",
                "{\"result\":{\"thread\":{\"id\":\"th-1\"}}}", WORKFLOW_2_STARTS, WORKFLOW_2_RESULT));

        JsonNode servers = run.launcher.processes.get(0).allWritten.stream().map(CodexAdapterTest::parse)
                .filter(n -> "thread/start".equals(n.path("method").asText())).findFirst().orElseThrow()
                .at("/params/config/mcp_servers");
        assertThat(servers.path("planted").toString()).isEqualTo("{\"enabled\":false}");
        assertThat(servers.path("relay").path("url").asText()).isEqualTo("http://127.0.0.1:8020/mcp-relay");
        assertThat(servers.path("relay").has("enabled")).isFalse();
        run.session.close();
    }

    @Test
    void noThreadIsOpenedWhenCodexDoesNotSayWhatIsRegistered() {
        CountingSource source = new CountingSource();
        AppServerScenarioRunner run = new AppServerScenarioRunner(source, Map.of("PATH", "/usr/bin"), () -> "t");
        run.launcher.config = null;
        var opening = CompletableFuture.supplyAsync(() -> run.adapter.open(run.request("th-1")));
        assertThatThrownBy(() -> {
            FakeAppServer.Process process = run.launcher.awaitStarted();
            process.awaitWritten();
            process.feed("{\"id\":1,\"result\":{\"userAgent\":\"x\"}}");
            opening.get(5, TimeUnit.SECONDS);
        }).hasRootCauseMessage("-32600: no config");
        assertThat(run.launcher.processes.get(0).allWritten).noneMatch(l -> l.contains("thread/resume"));
        assertThat(source.released).containsExactly(LeaseOutcome.DONE);
    }
}
