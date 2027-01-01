package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SubSessionStore;

/**
 * invariant — a turn the server's restart cut off goes on by itself, once, as the person whose turn it was: in a conversation of
 * one or of several people, in a room, in one a trigger opened and in the default chat. The words tell it to look at the current
 * state first and that a waiting card was not approved. A turn a person stopped is never brought back, nothing is sent once
 * somebody spoke or a turn stood after the cut, and a turn that keeps being cut off is let go. The default chat hears the result of
 * the continued turn, not of the cut one.
 *
 * Rule: AGH-I21b, DEP-D26
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.sub-session.poll-ms=3600000", "quvi.agent.sub-session.gather-ms=3600000"})
class RestartContinuationTest {

    private static final String ADA = "ada1";
    private static final String BOB = "bob1";

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        DefaultChatTest.Stage stage(SessionStore store) {
            return new DefaultChatTest.Stage(store);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private RoomService rooms;
    @Autowired
    private SubSessions subSessions;
    @Autowired
    private SubSessionReports reports;
    @Autowired
    private SubSessionStore links;
    @Autowired
    private TriggerTurns triggers;
    @Autowired
    private RestartContinuation continuation;
    @Autowired
    private List<Sweeper> sweepers;
    @Autowired
    private SessionStore store;
    @Autowired
    private UserSettingService settings;
    @Autowired
    private DefaultChatTest.Stage stage;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void people() {
        for (String table : List.of("quring_session_report", "quring_default_chat", "quring_text_store", "quring_node",
                "quring_event", "quring_session_member", "quring_generation", "quring_workflow", "quring_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String person : List.of(ADA, BOB)) {
            TestPermissions.account(jdbc, person);
            GroupRows.reach(jdbc, person, 7);
        }
        stage.reset();
        settings.save(new PersonKey(ADA), Map.of(UserSettingService.LANGUAGE, "en"));
    }

    @Test
    void aCutOffTurnGoesOnOnceAsItsPerson_toldToLookFirstAndThatNoCardWasApproved() {
        String id = conversation();
        sessions.say(id, ADA, "Send the report", null);
        restart();

        continuation.sweep();
        continuation.sweep();

        assertThat(stage.turns(id)).as("one cut is continued once").isEqualTo(2);
        assertThat(stage.lastWords(id)).startsWith("[Automatic]").contains("check the current state", "was not approved");
        assertThat(column(id, "user_id")).containsExactly(ADA, ADA);
        assertThat(column(id, "started_by")).containsExactly(null, SubSessionStore.STARTED_BY_RESTART);

        stage.end(id, "It had been sent already.");
        continuation.sweep();
        assertThat(stage.turns(id)).isEqualTo(2);
    }

    @Test
    void amongSeveralPeopleItIsTheTurnOfTheOneWhoAsked_notTheOwners() {
        String shared = conversation();
        store.addPerson(shared, BOB, "Bob");
        String agent = store.members(shared).stream().filter(m -> !m.isPerson()).findFirst().orElseThrow().name();
        sessions.say(shared, BOB, "@" + agent + " compare the two", null);
        restart();

        continuation.sweep();

        assertThat(column(shared, "user_id")).containsExactly(BOB, BOB);
    }

    @Test
    void inARoomItGoesOnToo_butNotForSomeoneWhoLeft() {
        String room = rooms.open(BOB, "Bob", new RoomsApi.RoomOpenRequest(List.of(ADA), null)).id();
        sessions.askInRoom(room, BOB, "Summarise this", null, null, null, adapter -> { });
        restart();
        continuation.sweep();
        assertThat(turnsOf(room)).containsExactly(BOB, BOB);

        String shared = conversation();
        store.addPerson(shared, BOB, "Bob");
        String agent = store.members(shared).stream().filter(m -> !m.isPerson()).findFirst().orElseThrow().name();
        sessions.say(shared, BOB, "@" + agent + " compare the two", null);
        jdbc.update("UPDATE quring_session_member SET left_at = ? WHERE session_id = ? AND member_id = ?",
                Timestamp.from(Instant.now()), shared, BOB);
        restart();
        continuation.sweep();
        assertThat(stage.turns(shared)).isEqualTo(1);
    }

    @Test
    void aTurnAPersonStoppedIsNotBroughtBack_evenWhenTheServerDiedBeforeItEnded() {
        String id = conversation();
        sessions.say(id, ADA, "Send the report", null);
        // 이 오케스트레이터는 멈추라는 말을 듣고도 끝을 알리지 않는다.
        sessions.interrupt(id, ADA);
        restart();

        continuation.sweep();

        assertThat(column(id, "workflow_status")).containsExactly("interrupted");
        assertThat(column(id, "interrupted_reason")).containsOnlyNulls();
        assertThat(stage.turns(id)).isEqualTo(1);
    }

    @Test
    void nothingIsSentOnceThePersonSpoke_orTheConversationIsGone_orTheCutIsOld() {
        String spoken = cut();
        sessions.say(spoken, ADA, "Never mind", null);
        stage.end(spoken, "All right.");
        String deleted = cut();
        sessions.delete(deleted, ADA);
        String old = cut();
        jdbc.update("UPDATE quring_workflow SET workflow_end = ? WHERE session_id = ?", LocalDateTime.ofInstant(
                Instant.now().minus(RestartContinuation.GIVE_UP).minusSeconds(5), ZoneOffset.UTC), old);

        assertThat(continuation.sweep()).isZero();
        assertThat(continuation.awaits(old)).isFalse();
    }

    @Test
    void aTurnThatIsCutOffAgainAndAgainIsLetGo() {
        String id = cut();
        for (int i = 0; i < RestartContinuation.IN_A_ROW + 3; i++) {
            continuation.sweep();
            if (stage.running(id) != null) {
                restart();
            }
        }
        assertThat(stage.turns(id)).isEqualTo(1 + RestartContinuation.IN_A_ROW);

        sessions.say(id, ADA, "Try once more", null);
        restart();
        continuation.sweep();
        assertThat(stage.turns(id)).as("the person's own words start the count again").isEqualTo(3 + RestartContinuation.IN_A_ROW);
    }

    @Test
    void aServerThatComesBackIsNotHandedEveryTurnAtOnce() {
        for (int i = 0; i < RestartContinuation.PER_SWEEP + 2; i++) {
            sessions.say(conversation(), ADA, "Work " + i, null);
        }
        restart();

        assertThat(continuation.sweep()).isEqualTo(RestartContinuation.PER_SWEEP);
        assertThat(continuation.sweep()).isEqualTo(2);
    }

    @Test
    void anInstanceThatLosesThePlaceDuringASweepLeavesTheRestToTheOther() {
        List<String> cut = List.of(conversation(), conversation());
        cut.forEach(id -> sessions.say(id, ADA, "Send the report", null));
        restart();
        RestartContinuation losing = new RestartContinuation(store, sessions, () -> "en", (key, work) -> {
            work.run();
            return true;
        }, () -> cut.stream().allMatch(id -> stage.turns(id) == 1), true, Clock.systemUTC());

        assertThat(losing.sweep()).isEqualTo(1);
        assertThat(continuation.sweep()).as("the instance that holds the place").isEqualTo(1);
        assertThat(cut).allSatisfy(id -> assertThat(stage.turns(id)).isEqualTo(2));
    }

    @Test
    void aTriggersTurnGoesOnAsTheTriggers_andTheTriggerWaitsForIt() {
        TriggerTurns.Started started = triggers.start(ADA, "Ada", 7L, 42L, "Nightly", "Read the log");
        restart();
        assertThat(triggers.reach(started.sessionId(), ADA)).isEqualTo(TriggerTurns.Reach.RUNNING);

        continuation.sweep();

        assertThat(jdbc.queryForList("SELECT trigger_id FROM quring_workflow WHERE session_id = ?", Long.class,
                started.sessionId())).containsExactly(42L, 42L);
        stage.end(started.sessionId(), "Nothing new.");
        assertThat(triggers.reach(started.sessionId(), ADA)).isEqualTo(TriggerTurns.Reach.IDLE);
    }

    @Test
    void theDefaultChatHearsTheContinuedTurnsResult_notTheCut() {
        settings.save(new PersonKey(ADA), Map.of(UserSettingService.DEFAULT_CHAT, "on"));
        String chat = subSessions.ensureDefaultChat(ADA, "Ada").orElseThrow();
        sessions.say(chat, ADA, "Have the totals made", null);
        String work = subSessions.open(chat, ADA, "none", "Totals", "Make the totals", null, "g", null, null, null, List.of(),
                null, false, null).sessionId();
        restart();

        reports.deliverWaiting();
        assertThat(stage.turns(chat)).as("the chat and the work are both about to go on").isEqualTo(1);

        continuation.sweep();
        assertThat(stage.lastWords(chat)).startsWith("[Automatic]");
        assertThat(stage.lastWords(work)).startsWith("[Automatic]");
        assertThat(links.runningFor(chat)).containsExactly(work);
        stage.end(chat, "Going on.");
        reports.deliverWaiting();
        assertThat(stage.turns(chat)).isEqualTo(2);

        stage.end(work, "The totals are 10.");
        reports.deliverWaiting();
        assertThat(stage.lastWords(chat)).contains("The totals are 10.").contains("1 update");
    }

    @Test
    void whenItWillNotGoOnTheDefaultChatHearsOfTheCut() {
        settings.save(new PersonKey(ADA), Map.of(UserSettingService.DEFAULT_CHAT, "on"));
        String chat = subSessions.ensureDefaultChat(ADA, "Ada").orElseThrow();
        sessions.say(chat, ADA, "Have the totals made", null);
        String work = subSessions.open(chat, ADA, "none", "Totals", "Make the totals", null, "g", null, null, null, List.of(),
                null, false, null).sessionId();
        stage.end(chat, "Started.");
        restart();
        jdbc.update("UPDATE quring_workflow SET workflow_end = ? WHERE session_id = ?", LocalDateTime.ofInstant(
                Instant.now().minus(Duration.ofHours(1)), ZoneOffset.UTC), work);

        reports.deliverWaiting();

        assertThat(stage.lastWords(chat)).contains("Totals", work);
    }

    @Test
    void turnedOffNothingIsContinuedOrWaitedFor() {
        String id = cut();
        RestartContinuation off = new RestartContinuation(store, sessions, () -> "en", (key, work) -> {
            work.run();
            return true;
        }, () -> true, false, Clock.systemUTC());

        assertThat(off.sweep()).isZero();
        assertThat(off.awaits(id)).isFalse();
    }

    private String conversation() {
        return sessions.create(ADA, "Ada", null, null, null, null).id();
    }

    private String cut() {
        String id = conversation();
        sessions.say(id, ADA, "Send the report", null);
        restart();
        return id;
    }

    /** 도는 턴을 돌리던 프로세스가 사라지고, 새 프로세스의 정리가 그 턴을 끊긴 것으로 적는다. */
    private void restart() {
        for (String id : jdbc.queryForList("SELECT session_id FROM quring_workflow WHERE workflow_status = 'running'",
                String.class)) {
            stage.vanish(id);
        }
        jdbc.update("UPDATE quring_workflow SET owner_instance = 'gone', owner_boot_id = 'gone'"
                + " WHERE workflow_status = 'running'");
        sweepers.stream().filter(s -> "workflow".equals(s.name())).forEach(Sweeper::sweep);
    }

    private List<String> turnsOf(String id) {
        return jdbc.queryForList("SELECT user_id FROM quring_workflow WHERE session_id = ? AND workflow_type = 'AGENT'"
                + " ORDER BY workflow_seq", String.class, id);
    }

    private List<String> column(String id, String name) {
        return jdbc.queryForList("SELECT " + name + " FROM quring_workflow WHERE session_id = ? ORDER BY workflow_seq",
                String.class, id);
    }
}
