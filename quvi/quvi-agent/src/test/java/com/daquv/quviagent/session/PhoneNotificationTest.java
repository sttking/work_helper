package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.push.PhoneStore;
import com.daquv.quviagent.push.Phones;
import com.daquv.quviagent.push.TestPhones;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.PersonCallStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.support.PersonTags;
import com.fasterxml.jackson.databind.JsonNode;

import jakarta.servlet.http.Cookie;

/**
 * invariant — what calls a person back rings their phones once, however many instances look: a session that waits for them, a
 * message where they had read everything, a finished answer, and an agent's call. Nothing rings for what they have read, for
 * what came in their quiet hours except another person's words in a room, or on a phone they signed out of. What is sent names
 * the kind and the conversation and holds no word of it. The person's test rings whatever the hour, or says why it cannot.
 *
 * Rule: MOB-C7, SBS-C9, SBS-C12, CVL-I18
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example", "quvi.agent.push.refresh-ms=0",
        "quvi.agent.push.grace-ms=0", "quvi.agent.push.look-ms=100", "quvi.agent.push.answer-wait-ms=1500",
        "quvi.agent.call.answer-wait-ms=300"})
class PhoneNotificationTest {

    @Autowired
    private SessionService sessions;
    @Autowired
    private SubSessions subSessions;
    @Autowired
    private SubSessionStore links;
    @Autowired
    private SessionStore store;
    @Autowired
    private RoomService rooms;
    @Autowired
    private PersonCallStore calls;
    @Autowired
    private PhoneCalls phoneCalls;
    @Autowired
    private PhoneStore phoneStore;
    @Autowired
    private Phones phones;
    @Autowired
    private PhoneWatch watch;
    @Autowired
    private TriggerTurns triggers;
    @Autowired
    private LoginSessions logins;
    @Autowired
    private UserSettingService settings;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private WebApplicationContext web;

    private MockMvc mvc;
    private TestPhones app;
    private TestPhones.Link link;
    private final String ada = "ada-" + id();
    private final String bob = "bob-" + id();
    private String login;

    /** 다음 일이 앞의 것과 다른 때로, 지금보다 뒤가 아니게 저장될 만큼 기다린다. */
    void settle() throws InterruptedException {
        Thread.sleep(5);
    }

    @BeforeEach
    void signedIn() {
        mvc = MockMvcBuilders.webAppContextSetup(web).build();
        app = TestPhones.of(web);
        TestPermissions.account(jdbc, ada);
        TestPermissions.account(jdbc, bob);
        settings.save(new PersonKey(ada), new HashMap<>(Map.of(UserSettingService.DEFAULT_CHAT, "off")));
        login = logins.open(ada);
        register(login, "phone-1", true);
        link = app.connect("phone-1");
        assertThat(link.status).isEqualTo(101);
    }

    @AfterEach
    void signedOut() {
        link.drop();
        logins.closeAll(ada);
    }

    private void register(String cookie, String token, boolean canShow) {
        try {
            mvc.perform(post("/api/auth/phone").cookie(new Cookie("quvi_login", cookie)).header("Origin", "https://quring.example")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"platform\":\"android\",\"key\":\"" + TestPhones.key(token)
                            + "\",\"name\":\"Model " + token + "\",\"canShow\":" + canShow + "}"))
                    .andExpect(status().isOk());
            settle();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    // ===== 무엇이 울리는가 =====

    @Test
    void aFinishedAnswerRingsOnce_howeverManyInstancesLook_andCarriesNoWord() throws Exception {
        String session = answered("The total is ninety");
        PhoneWatch other = new PhoneWatch(subSessions, sessions, store, calls, phoneStore, phones, () -> true,
                Clock.systemUTC(), 0, 0);

        CompletableFuture.allOf(CompletableFuture.runAsync(() -> watch.look(ada)),
                CompletableFuture.runAsync(() -> other.look(ada))).get(30, TimeUnit.SECONDS);
        watch.look(ada);

        assertThat(app.taken()).containsExactly("phone-1 answer /session/" + session);
        assertThat(app.frames().toString()).doesNotContain("ninety", "total", "how much");

        answerIn(session, "And 43");
        watch.look(ada);
        assertThat(app.taken()).as("the next answer is news again").hasSize(2);
    }

    @Test
    void whileTheLicenseRefusesNothingRings_andWhatStillWaitsRingsOnceItServes() throws Exception {
        AtomicBoolean serving = new AtomicBoolean(false);
        PhoneWatch licensed = new PhoneWatch(subSessions, sessions, store, calls, phoneStore, phones, serving::get,
                Clock.systemUTC(), 50, 0);
        licensed.start();
        try {
            asks();
            Thread.sleep(400);
            assertThat(app.taken()).isEmpty();

            serving.set(true);
            List<String> rung = new ArrayList<>();
            for (long until = System.currentTimeMillis() + 10_000; rung.isEmpty() && System.currentTimeMillis() < until;) {
                Thread.sleep(50);
                rung.addAll(app.taken());
            }
            assertThat(rung).hasSize(1);
        } finally {
            licensed.stop();
        }
    }

    @Test
    void ofManyInstancesOnlyOneTakesTheSameNews() throws Exception {
        for (int round = 0; round < 10; round++) {
            String news = "answer " + round;
            List<CompletableFuture<Boolean>> tries = IntStream.range(0, 6).mapToObj(
                    i -> CompletableFuture.supplyAsync(() -> phoneStore.claim(ada, "s1", news, 1L, null, "/session/s1"))).toList();
            assertThat(tries.stream().filter(CompletableFuture::join)).hasSize(1);
        }
    }

    @Test
    void whatWaitsInAnotherSessionRingsForTheDefaultChatItStandsIn_unlessThatSessionIsInFront() throws Exception {
        settings.save(new PersonKey(ada), new HashMap<>(Map.of(UserSettingService.DEFAULT_CHAT, "on")));
        String chat = session();
        assertThat(links.claimDefaultChat(ada, null, chat)).isTrue();
        String asking = asks();
        store.markRead(asking, ada, null);
        watch.look(ada);
        assertThat(app.taken()).as("the card is in front, in its own session").isEmpty();

        asks();
        watch.look(ada);
        assertThat(app.taken()).containsExactly("phone-1 waiting /session/" + chat);
    }

    @Test
    void whatIsReadDoesNotRing_andASessionThatWaitsDoes() throws Exception {
        String read = answered("done");
        store.markRead(read, ada, null);
        watch.look(ada);
        assertThat(app.taken()).isEmpty();

        String asking = asks();
        watch.look(ada);
        watch.look(ada);
        assertThat(app.taken()).containsExactly("phone-1 waiting /session/" + asking);

        app.reset();
        String inFront = asks();
        store.markRead(inFront, ada, null);
        watch.look(ada);
        assertThat(app.taken()).as("the question the person has in front").isEmpty();
    }

    @Test
    void wordsInARoomRingOnceUntilTheyAreRead_andATagRingsAgain() throws Exception {
        String room = room();
        say(room, "Here it is");
        watch.look(ada);
        say(room, "And one more thing");
        watch.look(ada);
        assertThat(app.taken()).containsExactly("phone-1 message /messages/" + room);

        String last = say(room, PersonTags.of(ada, "Ada", null) + " please look");
        watch.look(ada);
        watch.look(ada);
        assertThat(app.taken()).as("being tagged is news of its own").hasSize(2);

        rooms.read(room, ada, last);
        say(room, "Thanks");
        watch.look(ada);
        assertThat(app.taken()).as("everything before was read").hasSize(3);
    }

    @Test
    void inQuietHoursOnlyAPersonsWordsRing_andNothingRingsWhenTheyEnd() throws Exception {
        quietHours(true);
        answered("done");
        asks();
        String room = room();
        say(room, "Are you there?");
        watch.look(ada);
        assertThat(app.taken()).containsExactly("phone-1 message /messages/" + room);

        quietHours(false);
        watch.look(ada);
        assertThat(app.taken()).hasSize(1);
    }

    @Test
    void whatWaitsLongerThanTheScreensNeedIsLookedAtAgain() throws Exception {
        PhoneWatch patient = new PhoneWatch(subSessions, sessions, store, calls, phoneStore, phones, () -> true,
                Clock.systemUTC(), 0, Duration.ofMinutes(1).toMillis());
        answered("done");

        assertThat(patient.look(ada)).as("a screen may still say it was read").isPositive();
        assertThat(app.taken()).isEmpty();
    }

    // ===== 부름과 시험 =====

    @Test
    void aCallRingsThePhoneUnlessItsWordsAreWatched_andTheAgentIsToldTheTruth() throws Exception {
        String session = session();
        JsonNode rang = call(session);
        assertThat(rang.at("/data/ring").asText()).isEqualTo("rang");
        assertThat(rang.at("/data/message").asText()).contains("their phone did");
        assertThat(app.taken()).containsExactly("phone-1 call /session/" + session);
        watch.look(ada);
        assertThat(app.taken()).as("the words of a call are not an answer besides").hasSize(1);

        app.reset();
        assertThat(phoneCalls.ring(ada, session, PersonCallStore.WATCHING)).isEmpty();
        quietHours(true);
        assertThat(call(session).at("/data/ring").asText()).isEqualTo("quietHours");
        quietHours(false);
        assertThat(app.taken()).isEmpty();

        link.drop();
        JsonNode away = call(session);
        assertThat(away.at("/data/ring").asText()).isEqualTo("noScreen");
        assertThat(away.at("/data/message").asText()).contains("Model phone-1").contains("did not answer").contains("when it is back");
    }

    @Test
    void aTestRingsWhateverTheHour_andSaysWhyItCannot() throws Exception {
        quietHours(true);
        RingMyPhoneTool tool = new RingMyPhoneTool(phones, "s1", ada);
        JsonNode sent = json(tool.execute(null, "t1", RingMyPhoneTool.NAME, Map.of()));
        assertThat(sent.path("success").asBoolean()).isTrue();
        assertThat(app.taken()).containsExactly("phone-1 test /session/s1");

        app.answer("off");
        assertThat(tool.execute(null, "t1", RingMyPhoneTool.NAME, Map.of())).startsWith("{\"success\":false")
                .contains("off in that phone's own settings").doesNotContain(TestPhones.key("phone-1"));
        logins.close(login);
        assertThat(tool.execute(null, "t1", RingMyPhoneTool.NAME, Map.of())).startsWith("{\"success\":false")
                .contains("no phone of theirs is registered");
    }

    // ===== 끊김과 두 인스턴스 =====

    private TestPhones besides(AtomicBoolean takesPhones) {
        return TestPhones.besides(phoneStore, takesPhones, watch::stands, person -> true, Clock.systemUTC());
    }

    /** Where a phone comes back after its news stopped being fresh, so whether it still stands is asked. */
    private TestPhones muchLater() {
        return TestPhones.besides(phoneStore, new AtomicBoolean(true), watch::stands, person -> true,
                Clock.offset(Clock.systemUTC(), Duration.ofMinutes(1)));
    }

    @Test
    void whatCameWhileThePhoneWasAwayRingsOnceWhenItIsBack_onWhicheverInstance() throws Exception {
        link.drop();
        String session = answered("done");
        watch.look(ada);
        assertThat(app.taken()).isEmpty();

        TestPhones other = besides(new AtomicBoolean(true));
        other.connect("phone-1");
        assertThat(other.taken()).containsExactly("phone-1 answer /session/" + session);

        link = app.connect("phone-1");
        assertThat(app.taken()).as("the phone answered that it has it").isEmpty();
    }

    @Test
    void anAnswerLostOnTheWayBringsTheSameNoticeAgain_underTheSameName() throws Exception {
        app.answer(null);
        answered("done");
        watch.look(ada);
        app.taken();
        link.drop();
        link = app.connect("phone-1");
        app.taken();

        assertThat(app.frames()).as("the phone tells by its name that it had it").hasSize(2);
        assertThat(app.frames().get(0)).isEqualTo(app.frames().get(1));
    }

    @Test
    void whatWasSeenOrAnsweredMeanwhileDoesNotRingAnyMore() throws Exception {
        link.drop();
        String read = answered("done");
        String asked = asks();
        String room = room();
        String last = say(room, "Are you there?");
        String call = session();
        phones.tell(ada, Phones.Kind.CALL, "/session/" + call);
        String unread = answered("still new");
        watch.look(ada);
        settle();
        store.markRead(read, ada, null);
        store.markRead(call, ada, null);
        rooms.read(room, ada, last);

        TestPhones later = muchLater();
        later.connect("phone-1");
        assertThat(later.taken()).containsExactlyInAnyOrder("phone-1 waiting /session/" + asked, "phone-1 answer /session/" + unread);

        quietHours(true);
        String other = logins.open(ada);
        register(other, "phone-3", true);
        assertThat(watch.stands(new PhoneStore.Notice("n", ada, Phones.Kind.ANSWER, "/session/" + unread, Instant.now())))
                .as("the hours without ringing began meanwhile").isFalse();
    }

    @Test
    void aWaitingCardSeenWhileThePhoneWasAwayDoesNotRingWhenItIsBack() throws Exception {
        link.drop();
        String seen = asks();
        watch.look(ada);
        store.markRead(seen, ada, null);
        TestPhones back = muchLater();
        TestPhones.Link again = back.connect("phone-1");
        assertThat(back.taken()).as("the question is still open, and the person has it in front").isEmpty();
        again.drop();

        settings.save(new PersonKey(ada), new HashMap<>(Map.of(UserSettingService.DEFAULT_CHAT, "on")));
        String chat = session();
        assertThat(links.claimDefaultChat(ada, null, chat)).isTrue();
        String asking = asks();
        watch.look(ada);
        TestPhones unseen = muchLater();
        unseen.answer(null);
        again = unseen.connect("phone-1");
        assertThat(unseen.taken()).containsExactly("phone-1 waiting /session/" + chat);
        again.drop();

        store.markRead(asking, ada, null);
        TestPhones late = muchLater();
        late.connect("phone-1");
        assertThat(late.taken()).as("the card was seen in the session it comes from").isEmpty();
    }

    @Test
    void anInstanceThatOpensNoTurnsLetsThePhonesGo_andNothingIsLostOrRungTwiceOnTheWay() throws Exception {
        AtomicBoolean active = new AtomicBoolean(true);
        AtomicLong ahead = new AtomicLong();
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.now().plusSeconds(ahead.get());
            }
        };
        TestPhones old = TestPhones.besides(phoneStore, active, watch::stands, person -> true, clock);
        TestPhones.Link there = old.connect("phone-1");
        String first = answered("one");
        watch.look(ada);
        assertThat(old.taken()).containsExactly("phone-1 answer /session/" + first);

        active.set(false);
        ahead.set(11);
        old.taken();
        assertThat(there.closed).as("the proxy in front may still point here").isNull();
        ahead.set(22);
        old.taken();
        assertThat(there.closed.getCode()).isEqualTo(1012);

        app.reset();
        link.drop();
        String second = answered("two");
        watch.look(ada);
        link = app.connect("phone-1");
        assertThat(app.taken()).containsExactly("phone-1 answer /session/" + second);
        assertThat(old.taken()).hasSize(1);
    }

    @Test
    void aPhoneThatStopsAnsweringIsLetGo_soThatWhatItMissedGoesAgain() throws Exception {
        AtomicReference<Clock> now = new AtomicReference<>(Clock.systemUTC());
        Clock moving = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get().instant();
            }
        };
        TestPhones here = TestPhones.besides(phoneStore, new AtomicBoolean(true), watch::stands, person -> true, moving);
        TestPhones.Link silent = here.connect("phone-1");
        now.set(Clock.offset(Clock.systemUTC(), Duration.ofSeconds(61)));
        here.taken();
        assertThat(here.frames()).as("as often as the phone asked").containsExactly("{\"type\":\"beat\"}");
        silent.say("{\"type\":\"beat\"}");
        now.set(Clock.offset(Clock.systemUTC(), Duration.ofSeconds(125)));
        here.taken();
        now.set(Clock.offset(Clock.systemUTC(), Duration.ofSeconds(190)));
        here.taken();
        assertThat(silent.closed).isNotNull();
    }

    // ===== 누구의 휴대폰인가 =====

    @Test
    void aPasswordChangedInWebQuviSilencesEveryPhone_untilItIsSignedInAgain() throws Exception {
        register(logins.open(ada), "phone-2", true);
        // A sign-in that idled out has no live row left for quvi-data to end.
        logins.expire(login);
        TestPhones here = besides(new AtomicBoolean(true));
        TestPhones.Link held = here.connect("phone-1");
        assertThat(held.status).isEqualTo(101);

        for (String at : List.of("2026-12-26 09:00:00", "2026-12-26 09:00:01")) {
            changedInWebQuvi(at);
            assertThat(phoneStore.of(ada)).isEmpty();
            phones.tell(ada, Phones.Kind.CALL, "/session/s1");
            assertThat(here.taken()).isEmpty();
            assertThat(held.closed.getCode()).as("the app is told not to come back by itself").isEqualTo(1008);
            assertThat(here.connect("phone-1").status).isNotEqualTo(101);

            register(logins.open(ada), "phone-1", true);
            assertThat(phoneStore.of(ada)).extracting(PhoneStore.Phone::name).containsExactly("Model phone-1");
            here = besides(new AtomicBoolean(true));
            held = here.connect("phone-1");
            here.taken();
            here.reset();
        }
        phones.tell(ada, Phones.Kind.CALL, "/session/s2");
        assertThat(here.taken()).containsExactly("phone-1 call /session/s2");
    }

    /** What quvi-data writes on the account; its clock and zone are its own, so the time may lie before the registration or after. */
    private void changedInWebQuvi(String at) {
        jdbc.update("UPDATE quvi_user SET password_changed_at = ? WHERE user_id = ?", Timestamp.valueOf(at), ada);
    }

    @Test
    void aPhoneBelongsToTheSignInThatRegisteredIt_andGoesWithIt() throws Exception {
        String second = logins.open(ada);
        register(second, "phone-2", true);
        assertThat(phoneStore.of(ada)).hasSize(2);

        logins.close(second);
        assertThat(phoneStore.of(ada)).extracting(PhoneStore.Phone::name).containsExactly("Model phone-1");

        logins.expire(login);
        assertThat(phoneStore.of(ada)).as("a sign-in that only idled out was not ended by the person").hasSize(1);

        String bobs = logins.open(bob);
        register(bobs, "phone-1", true);
        app.taken();
        phones.tell(ada, Phones.Kind.CALL, "/session/s1");
        phones.tell(bob, Phones.Kind.CALL, "/session/s2");
        assertThat(app.taken()).as("the link of the person before rings for nobody").isEmpty();
        assertThat(link.closed.getCode()).as("and comes back as the new person's").isEqualTo(1012);
        assertThat(phoneStore.of(ada)).as("the phone is now another person's").isEmpty();
        assertThat(phoneStore.of(bob)).hasSize(1);
        logins.closeAll(bob);
        assertThat(phoneStore.of(bob)).as("a changed password signs every phone out").isEmpty();
    }

    @Test
    void aLinkOpensOnlyWithARegisteredKey_andEndsWithTheSignInOrTheAccount() throws Exception {
        assertThat(app.knock(null).status).isEqualTo(401);
        assertThat(app.knock("Bearer " + TestPhones.key("stranger")).status).isEqualTo(401);

        AtomicBoolean usable = new AtomicBoolean(true);
        TestPhones here = TestPhones.besides(phoneStore, new AtomicBoolean(true), watch::stands, person -> usable.get(), Clock.systemUTC());
        TestPhones.Link barred = here.connect("phone-1");
        usable.set(false);
        here.taken();
        assertThat(barred.closed.getCode()).as("a barred account").isEqualTo(1008);
        assertThat(here.connect("phone-1").status).isEqualTo(401);

        usable.set(true);
        TestPhones.Link signedOut = here.connect("phone-1");
        logins.close(login);
        phones.tell(ada, Phones.Kind.CALL, "/session/s1");
        assertThat(here.taken()).as("signed out: nothing more, even before the next recheck").isEmpty();
        assertThat(signedOut.closed.getCode()).isEqualTo(1008);
        assertThat(here.connect("phone-1").status).isEqualTo(401);
    }

    @Test
    void theDoorOpensOnlyToASignedInAppOfThisServer() throws Exception {
        String body = "{\"platform\":\"android\",\"key\":\"" + TestPhones.key("t") + "\",\"canShow\":true}";
        mvc.perform(post("/api/auth/phone").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/phone").cookie(new Cookie("quvi_login", login)).header("Origin", "https://evil.example")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/phone").cookie(new Cookie("quvi_login", login)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"platform\":\"android\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/phone").cookie(new Cookie("quvi_login", login)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"platform\":\"android\",\"key\":\"short\",\"canShow\":true}")).andExpect(status().isBadRequest());
    }

    // ===== 도움 =====

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private String session() {
        String session = "conv-" + id();
        store.open(session, null, "nativeloop", ada);
        return session;
    }

    private WorkflowLog begin(String session, String workflow) {
        WorkflowLog log = store.beginWorkflow(session, workflow, ada, e -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), "how much?", false)));
        return log;
    }

    private String answered(String answer) throws InterruptedException {
        String session = session();
        answerIn(session, answer);
        return session;
    }

    private void answerIn(String session, String answer) throws InterruptedException {
        String workflow = "turn-" + id();
        WorkflowLog log = begin(session, workflow);
        settle();
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), answer)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        settle();
    }

    private String asks() throws InterruptedException {
        String session = session();
        String workflow = "turn-" + id();
        WorkflowLog turn = begin(session, workflow);
        // 말한 사람은 거기까지 읽었다 — 같은 때에 온 질문은 읽은 것과 가를 수 없다.
        settle();
        turn.emit(new OrchestratorEvent.EntryStarted(workflow,
                new Entry.Question("q-" + id(), "Which month?", List.of(), true)));
        settle();
        return session;
    }

    private String room() {
        return rooms.open(bob, "Bob", new RoomsApi.RoomOpenRequest(List.of(ada), null)).id();
    }

    private String say(String room, String text) throws InterruptedException {
        String message = rooms.say(room, bob, new RoomsApi.SayRequest(text, null, null)).messageId();
        settle();
        return message;
    }

    private JsonNode call(String session) throws Exception {
        String said = new CallHumanTool(subSessions, sessions, store, calls, session, ada, Duration.ofMillis(300), phoneCalls)
                .execute(null, "t1", CallHumanTool.NAME, Map.of("message", "The backup failed."));
        settle();
        return json(said);
    }

    private void quietHours(boolean now) {
        ZonedDateTime here = ZonedDateTime.now(ZoneId.of("Pacific/Auckland"));
        DateTimeFormatter clock = DateTimeFormatter.ofPattern("HH:mm");
        Map<String, String> change = new HashMap<>();
        change.put(UserSettingService.QUIET_HOURS, !now ? null
                : clock.format(here.minusHours(2)) + "-" + clock.format(here.plusHours(2)) + " Pacific/Auckland");
        settings.save(new PersonKey(ada), change);
    }

    private static JsonNode json(String text) throws Exception {
        return JsonMappers.DEFAULT.readTree(text);
    }
}
