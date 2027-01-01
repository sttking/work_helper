package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.LeasesOf;
import com.daquv.quviagent.credential.FullAccount;
import com.daquv.quviagent.credential.FullAccountNotices;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.credential.OrchestratorCredentials;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.PersonCallStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionWaitStore;

/**
 * invariant — an account's 7-day usage takes its conversations off it in three steps. At 98% only those where nothing runs move; one
 * with background work, or whose sandbox does not answer, stays with its work untouched. At 99% those move too and that work
 * ends, which its wait or else the next turn says, and a running turn goes on where it is. At 100% a running turn is stopped,
 * its conversation moves and is continued a minute later on the new account by itself, unless the person spoke first. The System
 * Admins, and nobody else, are told of it in a conversation once per account and step however many instances read the usage, each
 * in their own language.
 *
 * Rule: AGH-I34, AGH-I21a
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay",
        "quvi.agent.nativeloop.follow-ups=false"})
class FullAccountMoveTest {

    @TempDir
    static Path root;

    @DynamicPropertySource
    static void pool(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.credentials.pool.root", () -> root.toString());
    }

    /** A sandbox whose left-over work and silence the test decides. */
    static final class Sandbox implements Executor {
        final Set<String> working = ConcurrentHashMap.newKeySet();
        final Set<String> silent = ConcurrentHashMap.newKeySet();
        final Set<String> ended = ConcurrentHashMap.newKeySet();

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
        public boolean hasBackgroundWork(String sessionId) {
            return working.contains(sessionId) || silent.contains(sessionId);
        }

        @Override
        public void endProcesses(String sessionId) throws IOException {
            if (silent.contains(sessionId)) {
                throw new IOException("docker is not running");
            }
            working.remove(sessionId);
            ended.add(sessionId);
        }

        @Override
        public void discard(String userId, String sessionId) {
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude")), "claude", a -> true);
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
    private OrchestratorAccounts accounts;
    @Autowired
    private Sandbox sandbox;
    @Autowired
    private SessionWaitStore waits;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private SystemAdminWords admins;
    @Autowired
    private SubSessions subSessions;
    @Autowired
    private PersonCallStore calls;
    @Autowired
    private UserSettingService settings;

    private final Map<String, ScriptedOrchestrator.Session> opened = new ConcurrentHashMap<>();
    private boolean oldAccountOut;
    private OrchestratorCredentials credentials;

    @BeforeEach
    void twoAccounts() {
        ScriptedOrchestrator.reset();
        ScriptedOrchestrator.afterOpen = s -> opened.put(s.orchestratorSessionId(), s);
        sandbox.working.clear();
        sandbox.silent.clear();
        sandbox.ended.clear();
        jdbc.update("DELETE FROM quring_claude_account");
        jdbc.update("UPDATE quring_session SET limit_stopped_at = NULL, limit_stopped_account = NULL");
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "full", "tok-full");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "room", "tok-room");
        oldAccountOut = true;
        CredentialSource source = new CredentialSource() {
            @Override
            public boolean canContinue(String stoppedAccount) {
                return oldAccountOut;
            }

            @Override
            public boolean canRun(String account) {
                return "room".equals(account);
            }
        };
        credentials = new OrchestratorCredentials(source, CredentialSource.none());
        sessions.credentials(credentials);
    }

    @AfterEach
    void noAccounts() {
        jdbc.update("DELETE FROM quring_lease WHERE lease_key LIKE 'full-account.%'");
        jdbc.update("DELETE FROM quring_person_call");
        jdbc.update("DELETE FROM quring_claude_account");
        jdbc.update("UPDATE quring_session SET credential_account = NULL, limit_stopped_at = NULL, limit_stopped_account = NULL");
    }

    private void readsAt(String ratio) {
        FullAccount.read(accounts, Map.of("tok-full", ratio, "tok-room", "0.2"));
    }

    /** A conversation on the full account whose first turn has ended. */
    private String idle() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.credentialAccount(id, "full");
        sessions.say(id, "ada", "hello", null);
        return id;
    }

    private String running() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.credentialAccount(id, "full");
        ScriptedOrchestrator.hangs = true;
        sessions.say(id, "ada", "a long task", null);
        ScriptedOrchestrator.hangs = false;
        ScriptedOrchestrator.stops = true;
        assertThat(sessions.turnRunning(id)).isTrue();
        return id;
    }

    private ScriptedOrchestrator.Session sessionOf(String id) {
        return opened.get("thread-" + id);
    }

    private String accountOf(String id) {
        return store.credentialAccount(id).orElse(null);
    }

    private boolean stopKept(String id) {
        return store.limitStops().stream().anyMatch(s -> s.sessionId().equals(id));
    }

    private void aMinuteLater() {
        new LimitContinuation(store, sessions, credentials, () -> "en", () -> true,
                Clock.fixed(Instant.now().plus(Duration.ofMinutes(2)), ZoneOffset.UTC)).sweep();
    }

    @Test
    void at98PercentOnlyConversationsWhereNothingRunsMove() {
        String idle = idle();
        String ownWork = idle();
        sessionOf(ownWork).background = true;
        String process = idle();
        sandbox.working.add(process);
        String silent = idle();
        sandbox.silent.add(silent);
        String running = running();

        readsAt("0.98");

        assertThat(accountOf(idle)).isEqualTo("room");
        assertThat(sessionOf(idle).closed).as("the next turn opens on the new account, whichever instance opens it").isTrue();
        assertThat(List.of(ownWork, process, silent, running)).allSatisfy(id -> {
            assertThat(accountOf(id)).isEqualTo("full");
            assertThat(sessionOf(id).closed).isFalse();
        });
        assertThat(sandbox.ended).isEmpty();
        assertThat(sessions.turnRunning(running)).isTrue();
    }

    // 2026-12-29: a trigger's conversation was moved between its opening and its first words. It was then opened on a record the
    // orchestrator had never written, and every turn failed: "No conversation found with session ID".
    @Test
    void aConversationMovedBeforeItsFirstWordsOpensNewAndNotOnARecordNobodyWrote() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.credentialAccount(id, "full");

        readsAt("0.98");
        assertThat(accountOf(id)).isEqualTo("room");
        assertThat(sessionOf(id).closed).isTrue();
        ScriptedOrchestrator.OPENED.clear();
        sessions.say(id, "ada", "hello", null);

        assertThat(ScriptedOrchestrator.OPENED).singleElement()
                .satisfies(r -> assertThat(r.orchestratorSessionId()).as("there is no record to go on with").isEmpty());
        assertThat(ScriptedOrchestrator.SAID).containsExactly("hello");
    }

    @Test
    void at99PercentBackgroundWorkEndsAndItsConversationMovesButARunningTurnGoesOn() {
        String ownWork = idle();
        sessionOf(ownWork).background = true;
        String process = idle();
        sandbox.working.add(process);
        String silent = idle();
        sandbox.silent.add(silent);
        String running = running();

        readsAt("0.99");

        assertThat(List.of(ownWork, process, silent)).allSatisfy(id -> {
            assertThat(accountOf(id)).isEqualTo("room");
            assertThat(sessionOf(id).closed).isTrue();
        });
        assertThat(sandbox.ended).containsExactlyInAnyOrder(ownWork, process);
        assertThat(accountOf(running)).isEqualTo("full");
        assertThat(sessions.turnRunning(running)).as("no turn is cut at 99%").isTrue();
        assertThat(stopKept(running)).isFalse();
    }

    private List<String> failuresIn(String id) {
        return store.entries(id, "ada", null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.Failure.class::isInstance).map(e -> ((Entry.Failure) e).reason()).toList();
    }

    @Test
    void theNextTurnSaysOnceThatTheMoveEndedWorkNoWaitTellsOf() {
        String idle = idle();
        String ownWork = idle();
        sessionOf(ownWork).background = true;
        String process = idle();
        sandbox.working.add(process);
        String waited = idle();
        sandbox.working.add(waited);
        LocalDateTime now = waits.now();
        waits.add(new SessionWaitStore.Wait("wait-" + waited, waited, "ada", null, "the build", SessionWaitStore.SANDBOX,
                "cmd-1", "{\"command\":\"make\"}", "/state", "[\"done\"]", "running", 1, now.plusHours(1), now.plusDays(1),
                null, null, null, now));

        readsAt("0.99");
        assertThat(List.of(idle, ownWork, process, waited)).allSatisfy(id -> {
            assertThat(accountOf(id)).isEqualTo("room");
            sessions.say(id, "ada", "go on", null);
            sessions.say(id, "ada", "and now", null);
        });

        assertThat(List.of(ownWork, process)).allSatisfy(id ->
                assertThat(failuresIn(id)).containsExactly("background_ended_by_reopening"));
        assertThat(failuresIn(idle)).isEmpty();
        assertThat(failuresIn(waited)).as("its wait tells of it").isEmpty();
    }

    @Test
    void at100PercentARunningTurnIsStoppedMovedAndContinuedByItselfOnce() {
        String id = running();

        readsAt("1.0");

        assertThat(sessions.turnRunning(id)).isFalse();
        assertThat(accountOf(id)).isEqualTo("room");
        assertThat(store.limitStops()).filteredOn(s -> s.sessionId().equals(id)).singleElement()
                .satisfies(s -> assertThat(s.account()).as("the account it was stopped on").isEqualTo("full"));
        ScriptedOrchestrator.SAID.clear();

        aMinuteLater();
        aMinuteLater();

        assertThat(ScriptedOrchestrator.SAID).singleElement().asString().contains("another account");
        assertThat(stopKept(id)).isFalse();
    }

    @Test
    void at100PercentAnIdleConversationMovesAndNothingIsSaidInIt() {
        String id = idle();
        ScriptedOrchestrator.SAID.clear();

        readsAt("1.0");
        aMinuteLater();

        assertThat(accountOf(id)).isEqualTo("room");
        assertThat(ScriptedOrchestrator.SAID).isEmpty();
    }

    @Test
    void whatThePersonSaysAfterTheStopTakesThePlaceOfTheContinuation() {
        String id = running();
        readsAt("1.0");

        sessions.say(id, "ada", "never mind, do this", null);
        ScriptedOrchestrator.SAID.clear();
        aMinuteLater();

        assertThat(ScriptedOrchestrator.SAID).isEmpty();
    }

    @Test
    void aMovedConversationIsContinuedEvenWhenTheAccountItLeftHasRoomAgain() {
        String id = running();
        readsAt("1.0");
        ScriptedOrchestrator.SAID.clear();
        oldAccountOut = false;

        aMinuteLater();

        assertThat(ScriptedOrchestrator.SAID).hasSize(1);
        assertThat(stopKept(id)).isFalse();
    }

    @Test
    void wordsSaidWhileAConversationIsMovedWaitAndOpenTheirTurnOnTheNewAccount() throws Exception {
        String id = idle();
        ScriptedOrchestrator.SAID.clear();
        AtomicReference<Thread> speaker = new AtomicReference<>();
        List<String> saidDuringTheMove = new CopyOnWriteArrayList<>();

        sessions.moveOffFullAccount(id, "full", OrchestratorAccounts.Step.IDLE, () -> {
            Thread t = new Thread(() -> sessions.say(id, "ada", "meanwhile", null));
            speaker.set(t);
            t.start();
            try {
                t.join(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            saidDuringTheMove.addAll(ScriptedOrchestrator.SAID);
            return store.moveCredentialAccount(id, "full", "room");
        });
        speaker.get().join(30_000);

        assertThat(saidDuringTheMove).isEmpty();
        assertThat(ScriptedOrchestrator.SAID).hasSize(1);
        assertThat(accountOf(id)).isEqualTo("room");
        assertThat(sessionOf(id).closed).as("the turn's session is a new one").isFalse();
    }

    @Test
    void aTurnThatWillNotStopStaysForTheNextReading() {
        String id = running();
        ScriptedOrchestrator.stops = false;

        readsAt("1.0");

        assertThat(accountOf(id)).isEqualTo("full");
        assertThat(sessionOf(id).closed).isFalse();

        ScriptedOrchestrator.stops = true;
        readsAt("1.0");
        assertThat(accountOf(id)).isEqualTo("room");
    }

    private FullAccountNotices noticesOf(String instance) {
        return new FullAccountNotices(FullAccountNotices.Told.sharedBy(
                LeasesOf.instance(context, new AgentInstance(instance, "boot-" + instance))), admins, Clock.systemUTC());
    }

    private List<Entry.SystemMessage> toldTo(String person) {
        return jdbc.queryForList("SELECT session_id FROM quring_session WHERE user_id = ?", String.class, person).stream()
                .flatMap(id -> store.saidSince(id, person, Instant.EPOCH, 10).stream()).map(SessionStore.Said::message)
                .filter(m -> Entry.SystemMessage.ACCOUNT_FULL.equals(m.code())).toList();
    }

    @Test
    void theSystemAdminsAreToldOnceWhicheverInstanceReads_andNobodyElse() {
        TestPermissions.account(jdbc, "root");
        TestPermissions.role(jdbc, "root", "SYSTEM_ADMIN");
        TestPermissions.account(jdbc, "sam");
        TestPermissions.role(jdbc, "sam", "SYSTEM_ADMIN");
        settings.save(new PersonKey("root"), Map.of(UserSettingService.LANGUAGE, "ko", UserSettingService.DEFAULT_CHAT, "off"));
        settings.save(new PersonKey("sam"), Map.of(UserSettingService.LANGUAGE, "en", UserSettingService.DEFAULT_CHAT, "on"));
        String chat = subSessions.ensureDefaultChat("sam", "Sam").orElseThrow();
        FullAccountNotices one = noticesOf("one");
        FullAccountNotices other = noticesOf("other");
        Map<String, String> usage = Map.of("tok-full", "0.98", "tok-room", "0.2");
        idle();
        String busy = running();

        FullAccount.read(accounts, usage, one);
        idle();
        FullAccount.read(accounts, usage, other);

        assertThat(toldTo("root")).as("no default chat: a conversation of its own").singleElement()
                .satisfies(m -> assertThat(m.detail()).contains("대화 1개를 room", "옮기지 못한 1개"));
        assertThat(store.saidSince(chat, "sam", Instant.EPOCH, 10)).singleElement()
                .satisfies(s -> assertThat(s.message().detail()).contains("automatically: 1.", "Not moved yet: 1."));
        assertThat(calls.open("sam")).as("rings like any word of the system in the default chat").hasSize(1);
        assertThat(toldTo("ada")).isEmpty();

        FullAccount.read(accounts, Map.of("tok-full", "1.0", "tok-room", "0.2"), other);
        assertThat(accountOf(busy)).isEqualTo("room");
        assertThat(toldTo("root")).hasSize(2).last()
                .satisfies(m -> assertThat(m.detail()).contains("100%", "1개는 돌던 답변을 멈추고"));
    }

    @Test
    void withNoAccountToMoveToTheSystemAdminsAreToldThatOnce() {
        TestPermissions.account(jdbc, "rita");
        TestPermissions.role(jdbc, "rita", "SYSTEM_ADMIN");
        settings.save(new PersonKey("rita"), Map.of(UserSettingService.LANGUAGE, "en", UserSettingService.DEFAULT_CHAT, "off"));
        String id = idle();
        Map<String, String> usage = Map.of("tok-full", "0.98", "tok-room", "0.985");

        FullAccount.read(accounts, usage, noticesOf("one"));
        FullAccount.read(accounts, usage, noticesOf("other"));

        assertThat(accountOf(id)).isEqualTo("full");
        assertThat(toldTo("rita")).as("the other account has no conversation on it").singleElement()
                .satisfies(m -> assertThat(m.detail()).contains("account full is at 98%", "no account to move"));
    }
}
