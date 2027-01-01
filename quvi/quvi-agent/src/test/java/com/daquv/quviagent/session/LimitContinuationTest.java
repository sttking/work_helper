package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.LimitKind;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.credential.OrchestratorCredentials;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — a turn that ends on an account's limit (rate or quota) is marked on the conversation with the account it ran on and
 * the time, and a minute later the app sends fixed words in as the owner's so the conversation carries on on another account; it is
 * sent once, waits while no other account can be handed out or background work runs there, is not sent when anything was said after
 * the stop, an app notice included, or while a question waits there, and is given up after seven days. A conversation of several
 * people goes on too, though the words mention no agent. An overload or a sign-in failure is not continued.
 *
 * Rule: AGH-I21a, DEP-D26
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class LimitContinuationTest {

    private static final Instant T0 = Instant.parse("2026-12-19T00:00:00Z");
    static final List<String> SAID = new CopyOnWriteArrayList<>();
    static final AtomicReference<SubmissionPublisher<OrchestratorEvent>> EVENTS = new AtomicReference<>();
    static final AtomicBoolean BACKGROUND = new AtomicBoolean();

    /** An orchestrator with its own record whose events the test publishes and whose words it keeps. */
    static final class FakeAdapter implements OrchestratorAdapter {
        @Override
        public String id() {
            return "claude";
        }

        @Override
        public boolean keepsOwnSessionId() {
            return true;
        }

        @Override
        public Capabilities capabilities() {
            return new Capabilities(true, true, true, false, false, false, false, false, false, false, null);
        }

        @Override
        public OrchestratorSession open(OpenRequest request) {
            SubmissionPublisher<OrchestratorEvent> publisher = new SubmissionPublisher<>(Runnable::run, 64);
            EVENTS.set(publisher);
            return (OrchestratorSession) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {OrchestratorSession.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "orchestratorSessionId":
                                return "thread-" + request.sessionId();
                            case "events":
                                return publisher;
                            case "say":
                                SAID.add(((UserInput) args[0]).text());
                                return SayMode.STARTED;
                            case "hasBackgroundWork":
                                return BACKGROUND.get();
                            default:
                                if (method.getReturnType() == Optional.class) {
                                    return Optional.empty();
                                }
                                return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                        }
                    });
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        FakeAdapter fakeAdapter() {
            return new FakeAdapter();
        }

        @Bean
        @Primary
        OrchestratorAdapters standingAdapters(FakeAdapter own) {
            return new OrchestratorAdapters(List.of(own), "claude", a -> true);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicBoolean canContinue = new AtomicBoolean(true);
    private final List<String> heldByRefusal = new CopyOnWriteArrayList<>();
    private BooleanSupplier opensTurns = () -> true;
    private Instant now = T0;
    private LimitContinuation continuation;

    @BeforeEach
    void ada() {
        SAID.clear();
        BACKGROUND.set(false);
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        canContinue.set(true);
        now = T0;
        CredentialSource source = new CredentialSource() {
            @Override
            public boolean canContinue(String stoppedAccount) {
                return canContinue.get();
            }

            @Override
            public void heldUntil(String account, Instant resetAt) {
                heldByRefusal.add(account + " " + resetAt);
            }
        };
        sessions.credentials(new OrchestratorCredentials(source, CredentialSource.none()));
        continuation = new LimitContinuation(store, sessions, new OrchestratorCredentials(source, CredentialSource.none()),
                () -> "en", () -> opensTurns.getAsBoolean(), new Clock() {
                    @Override
                    public java.time.ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    @Override
                    public Clock withZone(java.time.ZoneId zone) {
                        return this;
                    }

                    @Override
                    public Instant instant() {
                        return now;
                    }
                });
    }

    private String stopped(LimitKind kind) {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        jdbc.update("UPDATE quring_session SET credential_account = 'a' WHERE session_id = ?", id);
        EVENTS.get().submit(new OrchestratorEvent.Limit("w", kind, null, false));
        return id;
    }

    private long stops(String id) {
        return store.limitStops().stream().filter(s -> s.sessionId().equals(id)).count();
    }

    @Test
    void aQuotaStopIsMarkedWithItsAccountAndContinuedAMinuteLaterOnce() {
        String id = stopped(LimitKind.QUOTA);
        assertThat(store.limitStops()).filteredOn(s -> s.sessionId().equals(id)).singleElement()
                .satisfies(s -> assertThat(s.account()).isEqualTo("a"));
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?",
                java.sql.Timestamp.from(T0), id);

        now = T0.plusSeconds(30);
        continuation.sweep();
        assertThat(SAID).as("not before a minute").isEmpty();

        now = T0.plus(Duration.ofMinutes(2));
        continuation.sweep();
        continuation.sweep();

        assertThat(SAID).hasSize(1);
        assertThat(SAID.get(0)).contains("another account");
        assertThat(stops(id)).as("one stop is continued once").isZero();
    }

    @Test
    void aConversationOfSeveralPeopleGoesOnWithoutAMention() {
        String id = stopped(LimitKind.QUOTA);
        store.addPerson(id, "bob", "Bob");
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);
        now = T0.plus(Duration.ofMinutes(2));

        continuation.sweep();

        assertThat(SAID).as("the agent got the words, not only the thread").hasSize(1);
        assertThat(stops(id)).isZero();
    }

    @Test
    void anInstanceThatLosesThePlaceDuringASweepLeavesTheRestToTheOther() {
        List<String> stopped = List.of(stopped(LimitKind.QUOTA), stopped(LimitKind.QUOTA));
        stopped.forEach(id -> jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?",
                java.sql.Timestamp.from(T0), id));
        now = T0.plus(Duration.ofMinutes(2));
        opensTurns = SAID::isEmpty;

        continuation.sweep();

        assertThat(SAID).hasSize(1);
        assertThat(stopped.stream().mapToLong(this::stops).sum()).as("the other one still stands to be continued").isEqualTo(1);

        opensTurns = () -> true;
        continuation.sweep();
        assertThat(SAID).as("the instance that holds the place").hasSize(2);
        assertThat(stopped).allSatisfy(id -> assertThat(stops(id)).isZero());
    }

    @Test
    void anOverloadOrASignInFailureIsNotMarked() {
        assertThat(stops(stopped(LimitKind.UNAVAILABLE))).isZero();
        assertThat(stops(stopped(LimitKind.AUTH))).isZero();
        assertThat(stops(stopped(LimitKind.RATE))).isEqualTo(1);
    }

    @Test
    void itWaitsWhileNoOtherAccountCanBeHandedOutAndGoesWhenOneCan() {
        String id = stopped(LimitKind.QUOTA);
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);
        canContinue.set(false);
        now = T0.plus(Duration.ofMinutes(10));

        continuation.sweep();
        assertThat(SAID).isEmpty();
        assertThat(stops(id)).isEqualTo(1);

        canContinue.set(true);
        continuation.sweep();
        assertThat(SAID).hasSize(1);
    }

    @Test
    void itWaitsWhileBackgroundWorkRunsAndLooksAgainAfterFiveMinutes() {
        String id = stopped(LimitKind.QUOTA);
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);
        BACKGROUND.set(true);
        now = T0.plus(Duration.ofMinutes(2));

        continuation.sweep();
        assertThat(SAID).as("sending would end the work").isEmpty();
        assertThat(stops(id)).isEqualTo(1);

        BACKGROUND.set(false);
        now = T0.plus(Duration.ofMinutes(6));
        continuation.sweep();
        assertThat(SAID).as("not before five minutes").isEmpty();

        now = T0.plus(Duration.ofMinutes(7));
        continuation.sweep();
        assertThat(SAID).hasSize(1);
        assertThat(stops(id)).isZero();
    }

    @Test
    void whileAQuestionWaitsNothingIsSentAndItStaysOpen() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        jdbc.update("UPDATE quring_session SET credential_account = 'a' WHERE session_id = ?", id);
        sessions.say(id, "ada", "ask me", null);
        SAID.clear();
        String turn = "wf-" + id;
        EVENTS.get().submit(new OrchestratorEvent.WorkflowStarted(turn));
        EVENTS.get().submit(new OrchestratorEvent.EntryCompleted(turn, new Entry.Question("call-q", "Which one?", List.of(), true,
                List.of(new UserQuestion("", "Which one?", List.of(new UserQuestion.Option("A", null)), false)), null, true)));
        EVENTS.get().submit(new OrchestratorEvent.Limit(turn, LimitKind.QUOTA, null, false));
        EVENTS.get().submit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.FAILED, "limit"));
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);
        assertThat(store.openQuestions(id, "ada")).hasSize(1);
        now = T0.plus(Duration.ofMinutes(10));

        continuation.sweep();

        assertThat(SAID).isEmpty();
        assertThat(store.openQuestions(id, "ada")).as("the app's words are not its answer").hasSize(1);
    }

    @Test
    void theResetARefusalNamesIsGivenToTheAccountItStoppedOn() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        jdbc.update("UPDATE quring_session SET credential_account = 'a' WHERE session_id = ?", id);

        EVENTS.get().submit(new OrchestratorEvent.Limit("w", LimitKind.QUOTA, T0.plusSeconds(600), false));

        assertThat(heldByRefusal).containsExactly("a " + T0.plusSeconds(600));
    }

    @Test
    void whenAPersonSpokeAfterTheStopNothingIsSent() {
        String id = stopped(LimitKind.QUOTA);
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);

        sessions.say(id, "ada", "I am back", null);
        SAID.clear();
        now = T0.plus(Duration.ofMinutes(5));
        continuation.sweep();

        assertThat(SAID).isEmpty();
        assertThat(stops(id)).isZero();
    }

    @Test
    void whenAnAppNoticeWentOnWithTheConversationAfterTheStopNothingMoreIsSent() {
        String id = stopped(LimitKind.QUOTA);
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);

        sessions.tellAsApp(id, "ada", "the remote call ended");
        assertThat(SAID).as("the notice opened a turn").containsExactly("the remote call ended");
        SAID.clear();
        now = T0.plus(Duration.ofMinutes(5));
        continuation.sweep();

        assertThat(SAID).isEmpty();
        assertThat(stops(id)).isZero();
    }

    @Test
    void anAppNoticeLeftAsAMessageWithoutATurnTakesTheStopOffToo() {
        String id = stopped(LimitKind.QUOTA);
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);
        TestPermissions.clear(jdbc);
        assertThat(sessions.tellAsApp(id, "ada", "the remote call ended")).isNotNull();
        assertThat(SAID).as("no turn could start").isEmpty();

        TestPermissions.account(jdbc, "ada");
        now = T0.plus(Duration.ofMinutes(5));
        continuation.sweep();

        assertThat(SAID).isEmpty();
        assertThat(stops(id)).isZero();
    }

    @Test
    void aContinuationThatIsRefusedKeepsTheStopAndIsTriedAgain() {
        String id = stopped(LimitKind.QUOTA);
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);
        TestPermissions.clear(jdbc);
        now = T0.plus(Duration.ofMinutes(2));
        continuation.sweep();
        assertThat(SAID).isEmpty();
        assertThat(store.limitStops()).filteredOn(s -> s.sessionId().equals(id)).singleElement()
                .satisfies(s -> assertThat(s.at()).as("the same stop, so the seven days still count from it").isEqualTo(T0));

        TestPermissions.account(jdbc, "ada");
        now = T0.plus(Duration.ofMinutes(8));
        continuation.sweep();
        assertThat(SAID).hasSize(1);
        assertThat(stops(id)).isZero();
    }

    @Test
    void aStopOlderThanSevenDaysIsGivenUp() {
        String id = stopped(LimitKind.QUOTA);
        jdbc.update("UPDATE quring_session SET limit_stopped_at = ? WHERE session_id = ?", java.sql.Timestamp.from(T0), id);
        now = T0.plus(Duration.ofDays(8));

        continuation.sweep();

        assertThat(SAID).isEmpty();
        assertThat(stops(id)).isZero();
    }
}
