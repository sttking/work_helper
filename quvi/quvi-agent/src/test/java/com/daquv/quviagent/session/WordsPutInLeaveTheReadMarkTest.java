package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.words.Words;

/**
 * invariant — words nobody typed leave the read mark of the person they are said for where it was, whether they start a turn or
 * join one: the words that continue a turn stopped on an account's limit, the app's notice, and what an outside agent says in the
 * person's name. The person's own words raise it, the same words an outside agent sent before included. A turn that continues a
 * trigger's is that trigger's.
 *
 * Rule: CVL-I1
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class WordsPutInLeaveTheReadMarkTest {

    private static final String ADA = "ada";

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        StubAdapter stubAdapter(SessionStore store) {
            return new StubAdapter(store);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private StubAdapter adapter;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void ada() {
        adapter.drain();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, ADA);
    }

    @Test
    void theContinuationOfATriggersTurnIsTheTriggersAndReadsNothing() throws Exception {
        String id = answeredByTrigger();

        assertThat(sessions.continueAfterLimit(stopped(id), Words.in("en", "continue.limit"))).isTrue();
        finishTurn(id);

        assertUnread(id);
        assertThat(jdbc.queryForList("SELECT trigger_id FROM quring_workflow WHERE session_id = ?", Long.class, id))
                .containsExactly(7L, 7L);
    }

    @Test
    void theContinuationOfThePersonsOwnTurnReadsNothing() throws Exception {
        String id = sessions.create(ADA, "Ada", null, null, null, null).id();
        sessions.say(id, ADA, "how many orders", null);
        finishTurn(id);
        Long mark = readAt(id);
        assertThat(mark).as("the person's own words").isNotNull();

        sessions.continueAfterLimit(stopped(id), Words.in("ko", "continue.limit"));
        finishTurn(id);

        assertThat(readAt(id)).isEqualTo(mark);
    }

    @Test
    void anAppNoticeReadsNothing_whetherItOpensATurnOrJoinsOne() throws Exception {
        String id = answeredByTrigger();

        sessions.tellAsApp(id, ADA, OpenableAddresses.appNotice() + "\ndone");
        adapter.takesJoinedWords = true;
        sessions.tellAsApp(id, ADA, OpenableAddresses.appNotice() + "\ndone too");
        finishTurn(id);

        assertThat(messages(id)).isEqualTo(3);
        assertUnread(id);
    }

    @Test
    void whatAnOutsideAgentSaysReadsNothing_andTheSameWordsThePersonTypesDo() throws Exception {
        String id = answeredByTrigger();

        sessions.sayForClient(id, ADA, "and returns");
        adapter.takesJoinedWords = true;
        sessions.sayForClient(id, ADA, "by region");
        finishTurn(id);
        assertThat(messages(id)).isEqualTo(3);
        assertUnread(id);

        sessions.say(id, ADA, "by region", null);
        finishTurn(id);
        assertThat(readAt(id)).isNotNull();
    }

    @Test
    void whatAnOutsideAgentSaidOnAnotherInstanceReadsNothingWhereItJoins() throws Exception {
        String id = answeredByTrigger();
        store.stampNextTurn(id, 7L);
        sessions.say(id, ADA, "the next event", null);

        adapter.takesJoinedWords = true;
        assertThat(sessions.joinForClient(id, ADA, "by region", null).mode()).isEqualTo("joined");
        finishTurn(id);

        assertThat(messages(id)).isEqualTo(3);
        assertUnread(id);
    }

    private String answeredByTrigger() throws InterruptedException {
        String id = sessions.create(ADA, "Ada", null, null, null, null).id();
        store.stampNextTurn(id, 7L);
        sessions.say(id, ADA, "the morning summary", null);
        finishTurn(id);
        assertUnread(id);
        return id;
    }

    private SessionStore.LimitStop stopped(String id) {
        store.limitStopped(id, "a", Instant.now());
        return store.limitStops().stream().filter(s -> s.sessionId().equals(id)).findFirst().orElseThrow();
    }

    private void assertUnread(String id) {
        assertThat(readAt(id)).as("the person never looked").isNull();
        assertThat(sessions.find(id, ADA).orElseThrow().unread()).isTrue();
    }

    private Long readAt(String id) {
        return sessions.find(id, ADA).orElseThrow().readAt();
    }

    private int messages(String id) {
        return (int) store.entries(id, ADA, null, 50).stream()
                .filter(e -> e.entry() instanceof Entry.UserMessage).count();
    }

    private void finishTurn(String id) throws InterruptedException {
        adapter.step(3);
        until(() -> "idle".equals(sessions.find(id, ADA).orElseThrow().state()));
    }

    private static void until(BooleanSupplier met) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!met.getAsBoolean()) {
            assertThat(System.nanoTime()).as("in time").isLessThan(deadline);
            Thread.sleep(25);
        }
    }
}
