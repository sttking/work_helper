package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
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
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.pccall.AppNotices;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — the app's notice to a conversation goes in as its maker's next message and starts (or joins) the maker's turn, in a
 * conversation of several people too, where the maker's own message without an @mention of the agent starts none.
 *
 * incident — 2026-12-26: a PC call's outcome told right after the sweep's commit opened a turn whose token no other connection could
 * read, so the turn had no tools; another opened no turn at all and the outcome was lost.
 *
 * Rule: RD-I12
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class AppNoticeStartsTheMakersTurnTest {

    record Said(String speaker, String text) {
    }

    static final List<Said> SAID = new CopyOnWriteArrayList<>();
    /** For each turn, the turn tokens of its conversation another connection reads while the words go in. */
    static final List<Integer> TOKENS_SEEN = new CopyOnWriteArrayList<>();
    static final AtomicInteger REFUSALS = new AtomicInteger();

    /** An orchestrator that keeps what it is told and by whom. */
    static final class KeepingAdapter implements OrchestratorAdapter {
        private final JdbcTemplate jdbc;

        KeepingAdapter(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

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
            return (OrchestratorSession) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {OrchestratorSession.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "orchestratorSessionId":
                                return "thread-" + request.sessionId();
                            case "events":
                                return publisher;
                            case "refreshTurnCredentials":
                                if (REFUSALS.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                                    throw new IllegalStateException("the sandbox does not answer");
                                }
                                return null;
                            case "say":
                                UserInput input = (UserInput) args[0];
                                TOKENS_SEEN.add(CompletableFuture.supplyAsync(() -> jdbc.queryForObject(
                                        "SELECT COUNT(*) FROM quring_workflow_token WHERE session_id = ?", Integer.class,
                                        request.sessionId())).join());
                                SAID.add(new Said(input.speaker(), input.text()));
                                return SayMode.STARTED;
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
        KeepingAdapter keepingAdapter(JdbcTemplate jdbc) {
            return new KeepingAdapter(jdbc);
        }

        @Bean
        @Primary
        OrchestratorAdapters standingAdapters(KeepingAdapter own) {
            return new OrchestratorAdapters(List.of(own), "claude", a -> true);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private RoomStore rooms;
    @Autowired
    private AppNotices notices;
    @Autowired
    private PcCalls calls;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void people() {
        SAID.clear();
        TOKENS_SEEN.clear();
        REFUSALS.set(0);
        jdbc.update("DELETE FROM quring_pc_call");
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
    }

    @Test
    void inAConversationOfSeveralPeopleTheNoticeStartsTheMakersTurnWithoutAMention() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.addPerson(id, "bob", "Bob");

        assertThat(sessions.say(id, "ada", "lunch at noon?", null).mode()).as("the maker's own words call no agent").isEqualTo("posted");
        assertThat(SAID).isEmpty();

        notices.tell(id, "ada", "[데스크톱 앱 도구 결과 — 사람이 친 말이 아니라 앱이 넣은 알림이다]\nresult");

        assertThat(SAID).containsExactly(new Said("ada", "[데스크톱 앱 도구 결과 — 사람이 친 말이 아니라 앱이 넣은 알림이다]\nresult"));
    }

    @Test
    void aNoticeToARoomClosedToAgentsLeavesNothingInIt() {
        String room = rooms.openGroup(new SessionStore.Member("ada", SessionStore.Member.PERSON, "Ada", 0),
                List.of(new SessionStore.Member("bob", SessionStore.Member.PERSON, "Bob", 0)), null, false);

        notices.tell(room, "ada", "[데스크톱 앱 도구 결과 — 사람이 친 말이 아니라 앱이 넣은 알림이다]\nresult");

        assertThat(SAID).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ? AND workflow_type <> 'NOTICE'",
                Integer.class, room)).isZero();
    }

    @Test
    void aNoticeToAConversationThePersonIsNotInIsDropped() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        notices.tell(id, "bob", "anything");

        assertThat(SAID).isEmpty();
    }

    @Test
    void anUncollectedOutcomeOpensATurnWhoseTokenEveryConnectionReads() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        endedUncollected(id);

        calls.expire();

        awaitSaid(1);
        assertThat(SAID.get(0).text()).contains("up 3 days");
        assertThat(TOKENS_SEEN).as("the relay reads the token on its own connection").containsExactly(1);
    }

    @Test
    void aRefusalOpensATurnWhoseTokenEveryConnectionReads() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        calls.decide(remote(id), "ada", false, "laptop", "not now");

        awaitSaid(1);
        assertThat(SAID.get(0).text()).contains("not now");
        assertThat(TOKENS_SEEN).containsExactly(1);
    }

    @Test
    void anOutcomeWhoseTurnDidNotStartIsToldByTheNextSweep_once() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        String call = endedUncollected(id);
        REFUSALS.set(1);

        calls.expire();
        until(() -> REFUSALS.get() == 0 && untold(call));
        assertThat(SAID).isEmpty();

        calls.expire();
        awaitSaid(1);
        calls.expire();
        assertThat(SAID).hasSize(1);
        assertThat(untold(call)).isFalse();
    }

    private void awaitSaid(int turns) {
        until(() -> SAID.size() >= turns);
    }

    private static void until(BooleanSupplier met) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!met.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        assertThat(met.getAsBoolean()).as("in time").isTrue();
    }

    private boolean untold(String call) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call WHERE call_id = ? AND told_at IS NULL", Integer.class, call) == 1;
    }

    private String remote(String session) {
        return calls.create(new PcCalls.NewCall(session, "ada", "ship", PcCalls.REMOTE_EXEC, "acme",
                JsonMappers.DEFAULT.createObjectNode().put("command", "uptime").put("dir", "/srv/acme").put("alias", "web1"),
                true, null, List.of("remote")));
    }

    private String endedUncollected(String session) {
        String call = remote(session);
        jdbc.update("UPDATE quring_pc_call SET status = 'approved', decided_at = ? WHERE call_id = ?",
                LocalDateTime.now(ZoneOffset.UTC), call);
        calls.result(call, "ada", new PcCallApi.Result(true, 0, "up 3 days", null, null));
        jdbc.update("UPDATE quring_pc_call SET finished_at = ? WHERE call_id = ?",
                LocalDateTime.now(ZoneOffset.UTC).minusMinutes(2), call);
        return call;
    }
}
