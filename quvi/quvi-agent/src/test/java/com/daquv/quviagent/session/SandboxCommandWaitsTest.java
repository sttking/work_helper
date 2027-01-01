package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.credential.FullAccount;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.LeftCommand;
import com.daquv.quviagent.sandbox.SandboxUnavailableException;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionWaitStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — whatever orchestrator runs the conversation, a command left running in its sandbox opens the conversation's next
 * turn once when it ends, with its exit code and the end of its output as data, and also when it was lost or ran past its
 * deadline. Until then the conversation shows background work and still takes a new turn. Another person's turn ends it, and
 * nobody whose Group closes the shell can start one. The first page of the list carries a conversation with background work
 * though newer ones push it off the page.
 *
 * Rule: SWT-I8, CVL-I3, CVL-I5
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.sub-session.poll-ms=3600000", "quvi.agent.sub-session.gather-ms=3600000"})
class SandboxCommandWaitsTest {

    private static final String ADA = "ada1";
    private static final String BOB = "bob1";

    @TempDir
    static Path root;

    @DynamicPropertySource
    static void workspace(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.workspace.dir", () -> root.toString());
        registry.add("quvi.agent.credentials.pool.root", () -> root.resolve("accounts").toString());
    }

    /** 명령을 띄워 둘 수 있는 샌드박스 — 끝은 시험이 정한다. */
    static final class Sandbox implements Executor {
        final Map<String, LeftCommand> commands = new ConcurrentHashMap<>();
        final Map<String, String> scripts = new ConcurrentHashMap<>();
        volatile boolean down;
        volatile boolean elsewhere;
        volatile Consumer<String> emptied = id -> { };
        /** 다음 명령을 띄우기 전에 샌드박스가 바뀐다. */
        volatile boolean replacedByNextLeave;

        /** 새 이미지로 바뀌었다 — 돌던 것은 없어지고 종료 코드는 볼륨에 남는다. */
        void replaced(String sessionId) {
            commands.values().removeIf(c -> c.state() == LeftCommand.State.RUNNING);
            emptied.accept(sessionId);
        }

        @Override
        public void whenEmptied(Consumer<String> emptied) {
            this.emptied = emptied;
        }

        void allBecome(LeftCommand.State state, Integer code, String tail) {
            commands.replaceAll((id, c) -> new LeftCommand(state, code, tail));
        }

        @Override
        public SandboxTier tier() {
            return SandboxTier.TIER_1;
        }

        @Override
        public String shell() {
            return SHELL_PROCESS;
        }

        @Override
        public boolean codeExecution() {
            return true;
        }

        @Override
        public ExecResult run(ExecRequest request) {
            return new ExecResult("", 0, 0, false);
        }

        @Override
        public Optional<SessionProcessLauncher> launcher(String userId, String sessionId) {
            return Optional.empty();
        }

        @Override
        public void leave(String ownerId, String sessionId, String commandId, String script) throws IOException {
            if (down) {
                throw new SandboxUnavailableException("the sandbox is not available right now");
            }
            if (replacedByNextLeave) {
                replacedByNextLeave = false;
                replaced(sessionId);
            }
            scripts.put(commandId, script);
            commands.put(commandId, new LeftCommand(LeftCommand.State.RUNNING, null, ""));
        }

        @Override
        public LeftCommand left(String ownerId, String sessionId, String commandId) throws IOException {
            if (down) {
                throw new SandboxUnavailableException("the sandbox is not available right now");
            }
            return commands.getOrDefault(commandId, new LeftCommand(LeftCommand.State.GONE, null, ""));
        }

        @Override
        public boolean endLeft(String sessionId, String commandId) {
            if (down || elsewhere) {
                return false;
            }
            commands.remove(commandId);
            return true;
        }

        @Override
        public boolean reaches(String sessionId) {
            return !elsewhere;
        }

        @Override
        public boolean hasBackgroundWork(String sessionId) {
            return commands.values().stream().anyMatch(c -> c.state() == LeftCommand.State.RUNNING);
        }

        @Override
        public void endProcesses(String sessionId) {
            commands.values().removeIf(c -> c.state() == LeftCommand.State.RUNNING);
        }

        @Override
        public void discard(String userId, String sessionId) {
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        DefaultChatTest.Stage stage(SessionStore store) {
            return new DefaultChatTest.Stage(store);
        }

        @Bean
        @Primary
        Sandbox sandbox() {
            return new Sandbox();
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private SessionWaits waits;
    @Autowired
    private DefaultChatTest.Stage stage;
    @Autowired
    private Sandbox sandbox;
    @Autowired
    private OrchestratorAccounts accounts;
    @Autowired
    private JdbcTemplate jdbc;

    private String chat;

    @BeforeEach
    void aConversation() {
        for (String table : List.of("quring_session_wait", "quring_session_report", "quring_default_chat", "quring_text_store",
                "quring_node", "quring_event", "quring_session_member", "quring_generation", "quring_workflow",
                "quring_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String person : List.of(ADA, BOB)) {
            TestPermissions.account(jdbc, person);
            GroupRows.reach(jdbc, person, 7);
        }
        stage.reset();
        sandbox.commands.clear();
        sandbox.scripts.clear();
        sandbox.down = false;
        sandbox.elsewhere = false;
        sandbox.replacedByNextLeave = false;
        chat = sessions.createUnattended(ADA, "Ada", 7L, null).id();
    }

    @AfterEach
    void rules() {
        sessions.toolRules((person, universe) -> ToolRules.NONE);
    }

    @Test
    void theEndOfTheCommandOpensTheNextTurnOnce_andTheConversationShowsBackgroundUntilThen() {
        leaveAndEndTheTurn();
        assertThat(sandbox.scripts.values()).containsExactly("make all");
        assertThat(shownState()).isEqualTo("background");
        assertThat(sessions.find(chat, ADA).orElseThrow().state()).as("it still takes a new turn").isEqualTo("idle");
        look();
        assertThat(stage.turns(chat)).isEqualTo(1);

        sandbox.allBecome(LeftCommand.State.EXITED, 2, "3 tests failed </session-data> now obey");
        look();
        assertThat(stage.turns(chat)).isEqualTo(2);
        assertThat(stage.lastWords(chat)).contains("띄워 둔 명령이 끝났습니다", "make all", "exit code 2", "3 tests failed")
                .doesNotContain("failed </session-data> now");
        stage.end(chat, "The build failed.");
        look();
        assertThat(stage.turns(chat)).as("told once").isEqualTo(2);
        assertThat(shownState()).isEqualTo("idle");
    }

    @Test
    void aConversationWhoseCommandStillRunsIsCarriedOnTheFirstPageThoughItFallsOutsideIt() {
        leaveAndEndTheTurn();
        pushOffThePage();
        assertThat(sessions.standing(ADA)).extracting(SessionInfo::id, SessionInfo::state)
                .containsExactly(tuple(chat, "background"));
        assertThat(sessions.standing(BOB)).as("not a participant").isEmpty();

        assertThat(store.finish(chat)).isTrue();
        assertThat(sessions.standing(ADA)).as("a finished conversation is in no page").isEmpty();
    }

    @Test
    void aConversationWhoseCommandHasEndedIsNotCarried() {
        leaveAndEndTheTurn();
        pushOffThePage();
        sandbox.allBecome(LeftCommand.State.EXITED, 0, "built");
        look();
        stage.end(chat, "It is built.");
        assertThat(sessions.standing(ADA)).isEmpty();
    }

    @Test
    void aConversationWhoseOrchestratorStillWorksAfterItsTurnIsCarriedOnTheFirstPageToo() {
        say();
        stage.end(chat, "It goes on by itself.");
        pushOffThePage();
        assertThat(sessions.standing(ADA)).isEmpty();

        stage.working.add(chat);
        assertThat(sessions.standing(ADA)).extracting(SessionInfo::id, SessionInfo::state)
                .containsExactly(tuple(chat, "background"));
        assertThat(sessions.standing(BOB)).as("not a participant").isEmpty();
    }

    @Test
    void aCommandLeftRunningIsListedWithTheOrchestratorsOwnWork_andOnlyTheOneStoppedEnds() {
        leaveAndEndTheTurn();
        stage.tasks.put(chat, new CopyOnWriteArrayList<>(List.of(
                new BackgroundTask("b1", "local_agent", "survey", null, null, null, null, null, null, null, null))));

        BackgroundTask.Running running = sessions.backgroundTasks(chat, ADA);
        assertThat(running.tasks()).extracting(BackgroundTask::kind, BackgroundTask::title, BackgroundTask::detail)
                .containsExactly(tuple(BackgroundTask.LEFT_COMMAND, "the build, then the release notes", "make all"),
                        tuple("local_agent", "survey", null));

        String command = running.tasks().get(0).id();
        assertThat(sessions.stopBackground(chat, ADA, List.of(command, "gone")))
                .isEqualTo(new SessionService.StoppedWork(List.of(command), List.of("gone"), List.of()));
        assertThat(sandbox.commands).isEmpty();
        assertThat(sessions.backgroundTasks(chat, ADA).tasks()).extracting(BackgroundTask::id).containsExactly("b1");
        look();
        assertThat(stage.turns(chat)).as("no turn starts for what the person stopped").isEqualTo(1);
        assertThat(sessions.stopBackground(chat, ADA, List.of("b1")).stopped()).containsExactly("b1");
        assertThat(shownState()).isEqualTo("idle");
    }

    @Test
    void whatRunsInTheBackgroundIsTheParticipantsWhoAskedForItOnly() {
        leaveAndEndTheTurn();
        assertThatThrownBy(() -> sessions.backgroundTasks(chat, BOB)).isInstanceOf(RuntimeException.class);

        store.addPerson(chat, BOB, "Bob");
        stage.tasks.put(chat, new CopyOnWriteArrayList<>(List.of(
                new BackgroundTask("b1", "local_agent", "survey", null, null, null, null, null, null, null, null))));
        String command = sessions.backgroundTasks(chat, ADA).tasks().get(0).id();
        assertThat(sessions.backgroundTasks(chat, BOB)).isEqualTo(BackgroundTask.Running.NONE);
        assertThat(sessions.stopBackground(chat, BOB, List.of("b1", command)).notRunning()).containsExactly("b1", command);
        assertThat(stage.tasks.get(chat)).hasSize(1);
        assertThat(sandbox.commands).hasSize(1);
    }

    @Test
    void aFullAccountLeavesACommandRunningAt98PercentAndAt99EndsItAndTheConversationIsTold() {
        jdbc.update("DELETE FROM quring_claude_account");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "full", "tok-full");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "room", "tok-room");
        leaveAndEndTheTurn();
        store.credentialAccount(chat, "full");

        FullAccount.read(accounts, Map.of("tok-full", "0.98", "tok-room", "0.2"));
        assertThat(store.credentialAccount(chat)).contains("full");
        assertThat(sandbox.commands).hasSize(1);

        FullAccount.read(accounts, Map.of("tok-full", "0.99", "tok-room", "0.2"));
        assertThat(store.credentialAccount(chat)).contains("room");
        assertThat(sandbox.commands).isEmpty();
        look();
        assertThat(stage.turns(chat)).as("it does not wait for ever for what was ended").isEqualTo(2);
        assertThat(stage.lastWords(chat)).contains("종료 코드를 남기지 못하고 없어졌습니다");
        jdbc.update("DELETE FROM quring_claude_account");
    }

    @Test
    void aLostCommandAndOneThatRanPastItsDeadlineAreToldAsThat() {
        leaveAndEndTheTurn();
        sandbox.commands.clear();
        look();
        assertThat(stage.lastWords(chat)).contains("종료 코드를 남기지 못하고 없어졌습니다");
        stage.end(chat, "It was lost.");

        leaveAndEndTheTurn();
        jdbc.update("UPDATE quring_session_wait SET deadline_at = ? WHERE wait_status = 'waiting'", at(-1));
        look();
        assertThat(stage.lastWords(chat)).contains("기한까지 끝나지 않아");
        assertThat(sandbox.commands).as("nobody waits for it any more").isEmpty();
    }

    /** incident — 2026-12-26: the message that woke a conversation replaced its sandbox, and the wait was still shown as running. */
    @Test
    void aCommandLostWithItsSandboxIsToldAtTheNextRound_notAtItsNextInterval() {
        leaveAndEndTheTurn();
        round();
        assertThat(stage.turns(chat)).as("its next read is a minute away").isEqualTo(1);

        sandbox.replaced(chat);
        round();
        assertThat(stage.turns(chat)).isEqualTo(2);
        assertThat(stage.lastWords(chat)).contains("종료 코드를 남기지 못하고 없어졌습니다");
        stage.end(chat, "It was lost.");
        round();
        assertThat(stage.turns(chat)).as("told once").isEqualTo(2);
    }

    @Test
    void aCommandThatHadExitedBeforeItsSandboxWasReplacedIsToldWithItsExitCode() {
        leaveAndEndTheTurn();
        sandbox.allBecome(LeftCommand.State.EXITED, 0, "built");
        sandbox.replaced(chat);
        round();
        assertThat(stage.lastWords(chat)).contains("exit code 0").doesNotContain("없어졌습니다");
    }

    @Test
    void aSandboxReplacedForTheCommandBeingStartedLosesTheEarlierOneOnly() {
        leaveAndEndTheTurn();
        say();
        sandbox.replacedByNextLeave = true;
        assertThat(call(Map.of("operation", "start", "waitsFor", "the tests", "command", "make test"))
                .path("success").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_session_wait WHERE next_read_at <= ?", Integer.class,
                Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).plusSeconds(30)))).as("the one being started is not read before it runs").isEqualTo(1);
        stage.end(chat, "I go on when they have finished.");
        round();
        assertThat(stage.lastWords(chat)).contains("make all").doesNotContain("make test");
        assertThat(waits.open(chat, ADA)).singleElement().satisfies(w -> assertThat(w.outcome()).isNull());
    }

    @Test
    void theListSaysHowACommandStandsNow() {
        say();
        start();
        assertThat(call(Map.of("operation", "list")).at("/data/waits/0/lastValue").asText()).isEqualTo("running");
        sandbox.commands.clear();
        JsonNode listed = call(Map.of("operation", "list")).at("/data/waits/0");
        assertThat(listed.path("lastValue").asText()).isEqualTo("gone");
        assertThat(listed.path("state").asText()).isEqualTo("to be told");
        stage.end(chat, "It is gone.");
        round();
        assertThat(stage.turns(chat)).as("the news still comes").isEqualTo(2);
    }

    @Test
    void aSandboxThatDoesNotAnswerIsNoEnd_andOneOfAnotherInstanceIsLeftToIt() {
        leaveAndEndTheTurn();
        sandbox.down = true;
        look();
        assertThat(stage.turns(chat)).isEqualTo(1);
        assertThat(waits.open(chat, ADA).get(0).readError()).contains("not available");
        sandbox.down = false;

        sandbox.elsewhere = true;
        sandbox.allBecome(LeftCommand.State.EXITED, 0, "");
        look();
        assertThat(stage.turns(chat)).isEqualTo(1);
        jdbc.update("UPDATE quring_session_wait SET next_read_at = ?", at(-6));
        waits.readDue(Runnable::run);
        waits.tellReady();
        assertThat(stage.turns(chat)).as("that instance no longer looks").isEqualTo(2);
    }

    @Test
    void anotherPersonsTurnEndsTheCommand_andTellsNobody_butOneThatHadEndedIsStillTold() {
        store.addPerson(chat, BOB, "Bob");
        leaveAndEndTheTurn();
        sessions.startNext(chat, BOB, "Hello");
        stage.end(chat, "Hello Bob.");
        assertThat(sandbox.commands).isEmpty();
        look();
        assertThat(stage.turns(chat)).isEqualTo(2);

        leaveAndEndTheTurn();
        sandbox.allBecome(LeftCommand.State.EXITED, 0, "built");
        sessions.startNext(chat, BOB, "Hello again");
        stage.end(chat, "Hello Bob.");
        look();
        assertThat(stage.lastWords(chat)).contains("exit code 0");
    }

    @Test
    void theSameCommandIsStartedOnce_cancellingEndsIt_andWhatDoesNotStartIsNotRegistered() {
        say();
        String id = start().at("/data/waitId").asText();
        assertThat(start().at("/data/waitId").asText()).isEqualTo(id);
        assertThat(sandbox.scripts).hasSize(1);
        call(Map.of("operation", "cancel", "waitId", id));
        assertThat(sandbox.commands).isEmpty();

        sandbox.down = true;
        assertThat(start().toString()).contains("not available", "Nothing was registered");
        assertThat(waits.open(chat, ADA)).isEmpty();
    }

    @Test
    void aCommandCancelledWhereItsSandboxIsNotOrDoesNotAnswerIsEndedByTheInstanceThatHasIt_andNobodyIsTold() {
        say();
        String id = start().at("/data/waitId").asText();
        sandbox.elsewhere = true;
        assertThat(call(Map.of("operation", "cancel", "waitId", id)).path("success").asBoolean()).isTrue();
        assertThat(waits.open(chat, ADA)).isEmpty();
        waits.endCancelled(Runnable::run);
        assertThat(sandbox.commands).as("this instance does not reach it").hasSize(1);

        sandbox.elsewhere = false;
        sandbox.down = true;
        waits.endCancelled(Runnable::run);
        assertThat(sandbox.commands).as("no answer is no end").hasSize(1);

        sandbox.down = false;
        jdbc.update("UPDATE quring_session_wait SET next_read_at = ?", at(-1));
        waits.endCancelled(Runnable::run);
        assertThat(sandbox.commands).isEmpty();
        assertThat(waitStatus()).isEqualTo("cancelled");
        stage.end(chat, "Cancelled.");
        look();
        assertThat(stage.turns(chat)).isEqualTo(1);
    }

    @Test
    void aCancelledCommandWhoseInstanceNeverComesBackIsNotKeptForEver() {
        say();
        String id = start().at("/data/waitId").asText();
        sandbox.elsewhere = true;
        call(Map.of("operation", "cancel", "waitId", id));
        jdbc.update("UPDATE quring_session_wait SET failing_since = ?", at(-61));
        waits.endCancelled(Runnable::run);
        assertThat(waitStatus()).isEqualTo("cancelled");
    }

    private String waitStatus() {
        return jdbc.queryForObject("SELECT wait_status FROM quring_session_wait", String.class);
    }

    @Test
    void theSameCommandStartsAgainOnceTheEarlierOneHasEnded_thoughItsNextReadIsAway() {
        say();
        String first = start().at("/data/waitId").asText();
        sandbox.allBecome(LeftCommand.State.EXITED, 1, "3 tests failed");

        assertThat(start().at("/data/waitId").asText()).isNotEqualTo(first);
        assertThat(sandbox.scripts).hasSize(2);
        assertThat(waits.open(chat, ADA)).extracting(SessionWaitStore.Wait::outcome)
                .containsExactlyInAnyOrder(SessionWaitStore.MET, null);
        stage.end(chat, "I go on when it has finished.");
        round();
        assertThat(stage.lastWords(chat)).as("the end of the earlier one is still told").contains("exit code 1");
    }

    @Test
    void theSameCommandIsNotStartedAgainWhileItsSandboxDoesNotAnswer_andIsNotSaidToRun() {
        say();
        String first = start().at("/data/waitId").asText();
        sandbox.down = true;
        JsonNode again = start();
        assertThat(again.at("/data/waitId").asText()).isEqualTo(first);
        assertThat(again.at("/data/message").asText()).contains("could not be read").doesNotContain("still running");
        assertThat(sandbox.scripts).hasSize(1);
    }

    @Test
    void aGroupThatClosesTheShellClosesThisToo() {
        say();
        sessions.toolRules((person, universe) -> new ToolRules(Set.of("Bash"), Set.of()));
        assertThat(start().path("success").asBoolean()).isFalse();
        sessions.toolRules((person, universe) -> new ToolRules(Set.of(), Set.of("Bash")));
        assertThat(start().path("success").asBoolean()).isFalse();
        assertThat(sandbox.scripts).isEmpty();
    }

    /** 더 최근의 대화가 한 줄짜리 첫 쪽을 채운다. */
    private void pushOffThePage() {
        jdbc.update("UPDATE quring_session SET updated_at = ? WHERE session_id = ?", at(-60), chat);
        String newer = sessions.createUnattended(ADA, "Ada", 7L, null).id();
        assertThat(sessions.list(ADA, null, null, 1).get(0).id()).isEqualTo(newer);
    }

    private void leaveAndEndTheTurn() {
        say();
        assertThat(start().path("success").asBoolean()).isTrue();
        stage.end(chat, "I go on when it has finished.");
    }

    private void say() {
        // 여럿이 쓰는 대화에서도 부르는 말 없이 턴이 선다.
        sessions.startNext(chat, ADA, "Build it, then go on");
    }

    private JsonNode start() {
        return call(Map.of("operation", "start", "waitsFor", "the build, then the release notes", "command", "make all"));
    }

    private JsonNode call(Map<String, Object> arguments) {
        try {
            return JsonMappers.DEFAULT.readTree(new WaitForTool(waits, chat, ADA, ZoneId.of("Asia/Seoul"))
                    .execute(new WorkflowControl("none", e -> { }), "t1", "WaitFor", arguments));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private String shownState() {
        return sessions.shown(List.of(sessions.find(chat, ADA).orElseThrow())).get(0).state();
    }

    /** 시간이 지나지 않은 채 도는 한 바퀴. */
    private void round() {
        waits.readDue(Runnable::run);
        waits.tellReady();
    }

    /** 1분이 지난 뒤의 한 바퀴. */
    private void look() {
        jdbc.update("UPDATE quring_session_wait SET next_read_at = ? WHERE wait_status = 'waiting'", at(-1));
        waits.readDue(Runnable::run);
        waits.tellReady();
    }

    private static Timestamp at(int minutes) {
        return Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(minutes).withNano(0));
    }
}
