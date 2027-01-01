package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.coordination.LeasesOf;
import com.daquv.quviagent.coordination.PeerForward;
import com.daquv.quviagent.credential.FullAccount;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * invariant — while two instances share one DB, what a person or an agent does to a running turn reaches the instance that runs it,
 * with the caller's own credentials, and a conversation never gets a second turn: not when the words come from inside, not when that
 * instance does not answer. New work goes to the one instance that opens turns.
 *
 * Rule: SBS-A2, MSG-I19, RD-I12
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.sub-session.poll-ms=3600000", "quvi.agent.sub-session.gather-ms=3600000",
        "quvi.agent.instance-id=here", "quvi.agent.instance-address=http://here.invalid:8020",
        "quvi.agent.instance-key=the-instance-key",
        "quvi.agent.credentials.pool.root=target/two-instance-accounts"})
@AutoConfigureMockMvc
class TurnOnAnotherInstanceTest {

    private static final String ADA = "ada1";

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        DefaultChatTest.Stage stage(SessionStore store) {
            return new DefaultChatTest.Stage(store);
        }

        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return authorization -> "Bearer the-persons-own".equals(authorization)
                    ? Optional.of(new PersonKey(ADA)) : Optional.empty();
        }
    }

    private record Seen(String method, String target, String authorization, String forwardedBy, String body) {
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private RoomService rooms;
    @Autowired
    private RoomStore roomStore;
    @Autowired
    private DefaultChatTest.Stage stage;
    @Autowired
    private OrchestratorAccounts accounts;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private InstanceRole role;
    @Autowired
    private LeaseService leases;
    @Autowired
    private AgentInstance self;
    @Autowired
    private PeerForward peers;
    @Autowired
    private ObjectMapper json;

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private HttpServer peer;

    @BeforeEach
    void people() throws IOException {
        for (String table : List.of("quring_session_report", "quring_default_chat", "quring_text_store", "quring_node",
                "quring_event", "quring_session_member", "quring_generation", "quring_workflow", "quring_session",
                "quring_lease")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quring_instance WHERE instance_id = 'there'");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.account(jdbc, ADA);
        GroupRows.reach(jdbc, ADA, 7);
        stage.reset();
        holder("here");
        peer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        peer.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst(PeerForward.HEADER), body));
            byte[] answer = ("{\"workflowId\":\"w-there\",\"mode\":\"joined\",\"texts\":[\"still waiting\"],\"withdrawable\":true,\"attachments\":[[\"a.csv\"]],\"withdrawn\":true,\"sent\":true,"
                    + "\"tasks\":[{\"id\":\"b1\",\"kind\":\"local_agent\",\"title\":\"survey\"}],\"unlisted\":0,"
                    + "\"stopped\":[\"b1\"],\"notRunning\":[],\"failed\":[]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("X-From", "there");
            exchange.sendResponseHeaders(202, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        peer.start();
        jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at, address) VALUES "
                + "('there', 'boot-there', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)",
                "http://127.0.0.1:" + peer.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        peer.stop(0);
        holder("here");
        jdbc.update("DELETE FROM quring_instance WHERE instance_id = 'there'");
    }

    private void doesNotAnswer() {
        jdbc.update("UPDATE quring_instance SET address = ? WHERE instance_id = 'there'",
                "http://127.0.0.1:" + RefusingPort.take());
    }

    private void holder(String name) {
        jdbc.update("UPDATE quring_active_instance SET instance_id = ?", name);
    }

    private String runningThere() {
        return runningThere(sessions.create(ADA, null, null, null, null, null).id());
    }

    private String runningThere(String id) {
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, workflow_seq, workflow_type, workflow_status, "
                + "workflow_start, owner_instance, owner_boot_id, user_id) VALUES (?, ?, 1, 'AGENT', 'running', "
                + "CURRENT_TIMESTAMP, 'there', 'boot-there', ?)", "w-" + id, id, ADA);
        return id;
    }

    private MockHttpServletResponse send(String path, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", "Bearer the-persons-own")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    @Test
    void whatAPersonDoesToTheTurnGoesToItsInstanceAsItCame() throws Exception {
        String id = runningThere();

        MockHttpServletResponse said = send("/api/sessions/" + id + "/messages?x=1", "{\"text\":\"한 가지 더\"}");
        send("/api/sessions/" + id + "/interrupt", "{}");
        send("/api/sessions/" + id + "/decisions", "{\"approve\":true}");
        send("/api/rooms/" + id + "/messages", "{\"text\":\"@agent\"}");

        assertThat(said.getStatus()).isEqualTo(202);
        assertThat(said.getHeader("X-From")).isEqualTo("there");
        assertThat(said.getContentAsString()).contains("w-there");
        assertThat(seen).extracting(Seen::target).containsExactly("/api/sessions/" + id + "/messages?x=1",
                "/api/sessions/" + id + "/interrupt", "/api/sessions/" + id + "/decisions", "/api/rooms/" + id + "/messages");
        assertThat(seen.get(0)).isEqualTo(new Seen("POST", "/api/sessions/" + id + "/messages?x=1", "Bearer the-persons-own",
                "here", "{\"text\":\"한 가지 더\"}"));
        assertThat(stage.turns(id)).as("no turn stood here").isZero();
    }

    @Test
    void whenThatInstanceDoesNotAnswerNothingIsDoneHere() throws Exception {
        String id = runningThere();
        doesNotAnswer();

        assertThat(send("/api/sessions/" + id + "/messages", "{\"text\":\"more\"}").getStatus()).isEqualTo(409);
        assertThat(send("/api/sessions/" + id + "/delete", "{}").getStatus()).isEqualTo(409);

        assertThat(stage.turns(id)).isZero();
        assertThat(sessions.find(id, ADA)).as("not deleted").isPresent();
    }

    // 받고 답 없이 끊는다 — 답을 기다리다 시간이 다한 것과 같은 자리로 간다.
    private void takesAndNeverAnswers() {
        peer.removeContext("/");
        peer.createContext("/", exchange -> {
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(), null, null, null));
            exchange.close();
        });
    }

    @Test
    void aPersonsStopWhoseAnswerIsLostIsNotedAndSentOnce() throws Exception {
        String id = runningThere();
        takesAndNeverAnswers();

        MockHttpServletResponse stop = send("/api/sessions/" + id + "/interrupt", "{}");

        assertThat(stop.getStatus()).as("nobody is told that the turn stopped").isEqualTo(504);
        assertThat(stop.getContentAsString()).contains("server.answerLost");
        assertThat(stopNoted(id)).isTrue();
        assertThat(seen).extracting(Seen::target).containsExactly("/api/sessions/" + id + "/interrupt");
    }

    @Test
    void onlyAStopByAParticipantIsNotedWhenTheAnswerIsLost() throws Exception {
        String id = runningThere();
        takesAndNeverAnswers();

        assertThat(send("/api/sessions/" + id + "/messages", "{\"text\":\"more\"}").getStatus()).isEqualTo(504);
        assertThat(stopNoted(id)).as("words are no stop").isFalse();

        String strangers = runningThere(sessions.create("bob1", null, null, null, null, null).id());
        assertThat(send("/api/sessions/" + strangers + "/interrupt", "{}").getStatus()).isEqualTo(404);
        assertThat(stopNoted(strangers)).as("not one of its people").isFalse();
        assertThat(mvc.perform(post("/api/sessions/" + id + "/interrupt").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getStatus()).as("nobody").isEqualTo(401);
        assertThat(stopNoted(id)).isFalse();
    }

    @Test
    void whatWasPassedOnOnceIsAnsweredWhereItArrives() throws Exception {
        String id = runningThere();

        mvc.perform(post("/api/sessions/" + id + "/messages").header(PeerForward.HEADER, "there")
                .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"x\"}"));
        mvc.perform(get("/api/sessions/" + id));

        assertThat(seen).as("neither a request passed on already nor a read").isEmpty();
    }

    @Test
    void wordsFromInsideOpenNoSecondTurnBesideTheRunningOne() {
        String id = runningThere();

        assertThatThrownBy(() -> sessions.startNext(id, ADA, "a report")).isInstanceOf(SessionService.Rejected.class);
        sessions.tellAsApp(id, ADA, "a call ended");

        assertThat(stage.turns(id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_lease", Integer.class)).as("no place is left held").isZero();
    }

    @Test
    void anAgentsWordsStopAndAnswerReachTheTurnOnTheOtherInstance() {
        String id = runningThere();

        assertThat(sessions.sayAsAgent(id, ADA, "and this", List.of("a.csv"))).isEqualTo(new SessionService.Said("w-there", "joined"));
        sessions.interrupt(id, ADA);

        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/join",
                "/internal/instance/sessions/" + id + "/interrupt");
        assertThat(seen.get(0).body()).contains("\"attachments\":[\"a.csv\"]");
        assertThat(seen).extracting(Seen::authorization).containsOnly("Bearer the-instance-key");
        assertThat(jdbc.queryForObject("SELECT interrupted_reason FROM quring_workflow WHERE session_id = ?", String.class, id))
                .as("a stop is known even if that instance dies before it stops").isNotNull();
    }

    private void refusesAsBusy(Runnable meanwhile) {
        peer.removeContext("/");
        peer.createContext("/", exchange -> {
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(), null, null, null));
            meanwhile.run();
            byte[] answer = "{\"code\":\"session.busy\",\"message\":\"busy\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(409, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
    }

    @Test
    void anAppNoticeJoinsTheTurnOnTheOtherInstance() {
        String id = runningThere();

        assertThat(sessions.tellAsApp(id, ADA, "a call ended")).isEqualTo(new SessionService.Said("w-there", "joined"));

        assertThat(seen).singleElement().satisfies(s -> {
            assertThat(s.target()).isEqualTo("/internal/instance/sessions/" + id + "/join");
            assertThat(s.authorization()).isEqualTo("Bearer the-instance-key");
            assertThat(s.body()).contains("\"person\":\"" + ADA + "\"", "\"text\":\"a call ended\"");
        });
        assertThat(stage.turns(id)).isZero();
    }

    @Test
    void anAppNoticeTheTurnOnTheOtherInstanceCannotTakeStaysAsAMessage() {
        String id = runningThere();
        refusesAsBusy(() -> { });
        assertThat(sessions.tellAsApp(id, ADA, "a call ended").mode()).as("another person's turn").isEqualTo("posted");

        doesNotAnswer();
        assertThat(sessions.tellAsApp(id, ADA, "a call ended").mode()).as("no answer").isEqualTo("posted");
        assertThat(stage.turns(id)).isZero();
    }

    @Test
    void anAppNoticeOpensATurnHereWhenTheOneOnTheOtherInstanceEndsMeanwhile() {
        String id = runningThere();
        refusesAsBusy(() -> jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE session_id = ?", id));

        assertThat(sessions.tellAsApp(id, ADA, "a call ended").mode()).isEqualTo("started");
        assertThat(stage.turns(id)).isEqualTo(1);
    }

    @Test
    void closingANoticeRoomToAgentsStopsItsTurnOnTheOtherInstance() {
        String id = runningThere(roomStore.openNotice(ADA, "notice", 7, true));
        TestPermissions.grant(jdbc, ADA, RoomPermissions.NOTICE_ROOM_MANAGE);

        assertThat(rooms.noticeAgentAccess(ADA, id, false).agentsRead()).isFalse();

        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/stop");
        assertThat(seen).extracting(Seen::authorization).containsOnly("Bearer the-instance-key");
        assertThat(stopNoted(id)).isTrue();
    }

    @Test
    void aRoomWhoseTurnCannotBeReachedIsNotClosedButTheStopIsNoted() {
        String id = runningThere(roomStore.openNotice(ADA, "notice", 7, true));
        TestPermissions.grant(jdbc, ADA, RoomPermissions.NOTICE_ROOM_MANAGE);
        doesNotAnswer();

        assertThatThrownBy(() -> rooms.noticeAgentAccess(ADA, id, false))
                .isInstanceOfSatisfying(SessionService.Rejected.class, e -> assertThat(e.code()).isEqualTo("session.busy"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_session WHERE session_id = ? AND agents_closed_at IS NULL",
                Integer.class, id)).as("still open, so it can be closed again").isEqualTo(1);
        assertThat(stopNoted(id)).isTrue();
    }

    @Test
    void theInstanceThatRunsTheTurnStopsItWhenTheOtherOneClosesTheRoom() throws Exception {
        String id = sessions.create(ADA, null, null, null, null, null).id();
        sessions.say(id, ADA, "hello", null);
        stage.endWrittenAfterMs = 0;

        assertThat(mvc.perform(post("/internal/instance/sessions/" + id + "/stop").header("Authorization", "Bearer wrong")
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(sessions.turnRunning(id)).isTrue();

        assertThat(mvc.perform(post("/internal/instance/sessions/" + id + "/stop")
                .header("Authorization", "Bearer the-instance-key").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(sessions.turnRunning(id)).isFalse();
    }

    private boolean stopNoted(String id) {
        return "stop_requested".equals(jdbc.queryForObject("SELECT interrupted_reason FROM quring_workflow WHERE workflow_id = ?",
                String.class, "w-" + id));
    }

    @Test
    void wordsThatWaitInTheTurnOnTheOtherInstanceAreReadThere() {
        String id = runningThere();

        assertThat(sessions.waitingWords(id, ADA)).isEqualTo(new SessionService.WaitingWords(List.of("still waiting"), true, List.of(),
                List.of(List.of("a.csv"))));
        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/waiting");

        doesNotAnswer();
        assertThat(sessions.waitingWords(id, ADA).texts()).as("a screen still opens").isEmpty();
    }

    @Test
    void wordsThatWaitInTheTurnOnTheOtherInstanceAreWithdrawnThere() {
        String id = runningThere();

        assertThat(sessions.withdraw(id, ADA, "still waiting")).isTrue();
        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/withdraw");

        doesNotAnswer();
        assertThatThrownBy(() -> sessions.withdraw(id, ADA, "still waiting")).as("nobody is told they were withdrawn")
                .isInstanceOf(SessionService.Rejected.class);
    }

    @Test
    void workInTheBackgroundOfAConversationOnTheOtherInstanceIsReadAndStoppedThere() {
        String id = runningThere();

        assertThat(sessions.backgroundTasks(id, ADA).tasks()).extracting(BackgroundTask::id).containsExactly("b1");
        assertThat(sessions.stopBackground(id, ADA, List.of("b1")).stopped()).containsExactly("b1");
        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/background",
                "/internal/instance/sessions/" + id + "/stop-background");
        assertThat(seen.get(1).body()).contains("\"b1\"");

        doesNotAnswer();
        assertThatThrownBy(() -> sessions.backgroundTasks(id, ADA)).as("not read as nothing running")
                .isInstanceOf(SessionService.Rejected.class);
        assertThatThrownBy(() -> sessions.stopBackground(id, ADA, List.of("b1")))
                .isInstanceOf(SessionService.Rejected.class);
    }

    @Test
    void wordsThatWaitInTheTurnOnTheOtherInstanceAreSentNowThere() {
        String id = runningThere();

        assertThat(sessions.sendNow(id, ADA)).isTrue();
        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/send-now");

        doesNotAnswer();
        assertThatThrownBy(() -> sessions.sendNow(id, ADA)).as("nobody is told they were sent")
                .isInstanceOf(SessionService.Rejected.class);
    }

    @Test
    void newWorkGoesToTheInstanceThatOpensTurnsAndNowhereElse() throws Exception {
        String idle = sessions.create(ADA, null, null, null, null, null).id();
        holder("there");

        assertThat(send("/api/sessions", "{\"message\":\"new\"}").getStatus()).isEqualTo(202);
        assertThat(send("/api/sessions/" + idle + "/messages", "{\"text\":\"next\"}").getStatus()).isEqualTo(202);
        assertThat(seen).hasSize(2);

        doesNotAnswer();
        assertThat(send("/api/sessions/" + idle + "/messages", "{\"text\":\"next\"}").getStatus()).isEqualTo(503);
        assertThat(stage.turns(idle)).isZero();
    }

    @Test
    void aTurnOpenedHereIsSeenRunningAndThePlaceIsLetGo() throws Exception {
        String id = sessions.create(ADA, null, null, null, null, null).id();

        assertThat(sessions.say(id, ADA, "hello", null).mode()).isEqualTo("started");

        assertThat(stage.turns(id)).isEqualTo(1);
        long until = System.currentTimeMillis() + 5_000;
        while (jdbc.queryForObject("SELECT COUNT(*) FROM quring_lease WHERE lease_key LIKE 'turn:%'", Integer.class) > 0
                && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_lease WHERE lease_key LIKE 'turn:%'", Integer.class)).isZero();
    }

    @Test
    void thePlaceIsHeldPastItsExpiryUntilTheTurnIsRecorded() throws Exception {
        String id = sessions.create(ADA, null, null, null, null, null).id();
        LeaseService there = LeasesOf.instance(context, new AgentInstance("there", "boot-there"));
        AtomicBoolean running = new AtomicBoolean();
        TurnPlace place = new TurnPlace(role, leases, store, self, peers, json, "the-instance-key", 2);
        try {
            CompletableFuture<SessionService.Said> opened = CompletableFuture.supplyAsync(() -> place.open(id, running::get, () -> {
                sleep(4_000);
                running.set(true);
                return new SessionService.Said("w-" + id, "started");
            }, Duration.ofSeconds(1), null), command -> new Thread(command).start());
            sleep(500);

            long until = System.currentTimeMillis() + 7_000;
            while (System.currentTimeMillis() < until) {
                assertThat(there.tryAcquire("turn:" + id, 60)).as("taken by the other instance").isFalse();
                sleep(100);
            }
            assertThat(opened.get(5, TimeUnit.SECONDS).mode()).isEqualTo("started");

            runningThere(id);
            until = System.currentTimeMillis() + 1_500;
            boolean free = false;
            while (!free && System.currentTimeMillis() < until) {
                sleep(50);
                free = there.tryAcquire("turn:" + id, 60);
            }
            assertThat(free).as("let go once the turn is recorded").isTrue();
        } finally {
            place.stop();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    // incident 2026-12-31: 쉬던 대화를 다시 여는 데 5초가 넘게 걸리는 동안 온 말이 모두 session.busy 로 거절됐다.
    @Test
    void wordsSaidWhileATurnIsBeingOpenedJoinItInTheOrderTheyCame() throws Exception {
        String id = sessions.create(ADA, null, null, null, null, null).id();
        stage.opensAfterMs = 6_000;

        List<CompletableFuture<SessionService.Said>> said = new ArrayList<>();
        for (String words : List.of("first", "second", "third", "fourth")) {
            said.add(CompletableFuture.supplyAsync(() -> sessions.say(id, ADA, words, null), command -> new Thread(command).start()));
            Thread.sleep(300);
        }

        assertThat(said).extracting(s -> s.get(20, TimeUnit.SECONDS).mode()).containsExactly("started", "joined", "joined", "joined");
        assertThat(stage.allWords(id)).containsExactly("first", "second", "third", "fourth");
        assertThat(stage.turns(id)).isEqualTo(1);
    }

    @Test
    void workThatTriesAgainByItselfDoesNotWaitForASlowOpening() throws Exception {
        String id = sessions.create(ADA, null, null, null, null, null).id();
        stage.opensAfterMs = 8_000;
        CompletableFuture<SessionService.Said> first = CompletableFuture.supplyAsync(() -> sessions.say(id, ADA, "first", null),
                command -> new Thread(command).start());
        Thread.sleep(300);

        assertThatThrownBy(() -> sessions.startNext(id, ADA, "a report"))
                .isInstanceOfSatisfying(SessionService.Rejected.class, e -> assertThat(e.code()).isEqualTo("session.busy"));

        assertThat(first.isDone()).as("refused before the turn stood").isFalse();
        assertThat(first.get(20, TimeUnit.SECONDS).mode()).isEqualTo("started");
        assertThat(stage.allWords(id)).containsExactly("first");
    }

    @Test
    void aPersonsWordsJoinTheTurnTheOtherInstanceWasOpeningWhenTheyCame() throws Exception {
        String id = sessions.create(ADA, null, null, null, null, null).id();
        jdbc.update("INSERT INTO quring_lease (lease_key, owner_instance_id, owner_boot_id, leased_until) VALUES "
                + "(?, 'there', 'boot-there', DATEADD('SECOND', 60, CURRENT_TIMESTAMP))", "turn:" + id);
        CompletableFuture<MockHttpServletResponse> said = CompletableFuture.supplyAsync(() -> {
            try {
                return send("/api/sessions/" + id + "/messages", "{\"text\":\"one more\"}");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, command -> new Thread(command).start());
        Thread.sleep(500);
        runningThere(id);
        jdbc.update("DELETE FROM quring_lease WHERE lease_key = ?", "turn:" + id);

        MockHttpServletResponse answer = said.get(20, TimeUnit.SECONDS);

        assertThat(answer.getStatus()).isEqualTo(200);
        assertThat(answer.getContentAsString()).contains("w-there", "joined");
        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/join");
        assertThat(seen.get(0).body()).contains("one more");
        assertThat(stage.turns(id)).as("no turn stood here").isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_lease", Integer.class)).as("no place is left held").isZero();
    }

    @Test
    void aFullAccountsConversationIsMovedByTheInstanceThatHoldsItsSessionWhileThatOneLives() {
        jdbc.update("DELETE FROM quring_claude_account");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "full", "tok-full");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "room", "tok-room");
        String running = runningThere();
        String idle = runningThere();
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE session_id = ?", idle);
        String here = sessions.create(ADA, null, null, null, null, null).id();
        List.of(running, idle, here).forEach(id -> store.credentialAccount(id, "full"));

        FullAccount.read(accounts, Map.of("tok-full", "1.0", "tok-room", "0.2"));

        assertThat(store.credentialAccount(here)).contains("room");
        assertThat(store.credentialAccount(idle)).as("only that instance sees background work in it").contains("full");
        assertThat(store.credentialAccount(running)).as("that instance stops its own turn").contains("full");
        assertThat(store.limitStops()).isEmpty();

        jdbc.update("DELETE FROM quring_instance WHERE instance_id = 'there'");
        FullAccount.read(accounts, Map.of("tok-full", "1.0", "tok-room", "0.2"));
        assertThat(store.credentialAccount(idle)).as("nobody holds it any more").contains("room");
        jdbc.update("DELETE FROM quring_claude_account");
    }

    @Test
    void theInstanceThatRanTheLastTurnIsAskedToLetGoBeforeTheNextOneOpensHere() {
        String id = runningThere();
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE session_id = ?", id);

        assertThat(sessions.say(id, ADA, "next", null).mode()).isEqualTo("started");
        assertThat(seen).extracting(Seen::target).containsExactly("/internal/instance/sessions/" + id + "/let-go");
        assertThat(seen).extracting(Seen::authorization).containsOnly("Bearer the-instance-key");
        assertThat(stage.turns(id)).isEqualTo(1);
    }

    @Test
    void aTurnOpensHereAlthoughTheInstanceOfTheLastOneDoesNotAnswer() {
        String id = runningThere();
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE session_id = ?", id);
        doesNotAnswer();

        assertThat(sessions.say(id, ADA, "next", null).mode()).isEqualTo("started");
        assertThat(stage.turns(id)).isEqualTo(1);
    }

    @Test
    void aTurnRecordedAsCutWhileThisInstanceStoodStillIsStoppedHere() {
        String id = sessions.create(ADA, null, null, null, null, null).id();
        sessions.say(id, ADA, "hello", null);
        stage.endWrittenAfterMs = 0;

        sessions.stopTurnsCutElsewhere();
        assertThat(sessions.turnRunning(id)).as("a turn that is not cut goes on").isTrue();

        jdbc.update("UPDATE quring_workflow SET workflow_status = 'interrupted', interrupted_reason = 'owner_lost' "
                + "WHERE session_id = ?", id);
        sessions.stopTurnsCutElsewhere();
        assertThat(sessions.turnRunning(id)).isFalse();
    }
}
