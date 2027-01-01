package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.RoomSettings;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.words.InEnglish;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — an agent writes into a room only what the person pressed send on: nothing leaves while the card waits or
 * when they decline, nobody else's press counts, the words that go are the ones the person last saw, and a room closed to
 * agents takes nothing — not even one closed while the card waited. What an agent does to a room itself, leaving or
 * taking words back, likewise happens only on the person's press, on a card that says what it does: the answer it would
 * show the others, what a notice room is now and becomes.
 *
 * Rule: MSG-I11, MSG-I23, MSG-I19, AGH-I35
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model"})
@ExtendWith(InEnglish.class)
class SendRoomMessageTest {

    private static final String ADA = "ada1";
    private static final String BOB = "bob1";
    private static final String CAROL = "carol1";
    private static final String CHAT = "chat-of-ada";
    private static final Path ROOT = tempRoot();

    @DynamicPropertySource
    static void workspace(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.workspace.dir", ROOT::toString);
    }

    @AfterAll
    static void removeRoot() throws IOException {
        try (Stream<Path> all = Files.walk(ROOT)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private RoomService rooms;
    @Autowired
    private Accounts accounts;
    @Autowired
    private Relay relay;
    @Autowired
    private AgentInstance self;
    @Autowired
    private RoomSettings roomSettings;
    @Autowired
    private SessionStore store;
    @Autowired
    private RoomStore roomStore;
    @Autowired
    private SessionWorkspaceService files;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private final BlockingQueue<Entry.Confirmation> cards = new LinkedBlockingQueue<>();
    private Entry.Confirmation ended;
    private CompletableFuture<JsonNode> lastCall;

    @BeforeEach
    void people() {
        for (String table : List.of("quring_message_reaction", "quring_room_file", "quring_default_chat", "quring_text_store", "quring_node",
                "quring_event", "quring_session_member", "quring_workflow", "quring_session", "quring_confirmation")) {
            jdbc.update("DELETE FROM " + table);
        }
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String person : List.of(ADA, BOB, CAROL)) {
            TestPermissions.account(jdbc, person);
        }
        store.open(CHAT, null, "nativeloop", ADA);
        // 확인은 도는 턴의 것만 결정을 받는다.
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, workflow_seq, workflow_type, "
                + "workflow_status, workflow_start, owner_instance, owner_boot_id) VALUES ('turn-1', ?, 1, 'AGENT', "
                + "'running', CURRENT_TIMESTAMP, ?, ?)", CHAT, self.instanceId(), self.bootId());
    }

    @AfterEach
    void settingsBack() {
        jdbc.update("DELETE FROM quring_deployment_setting");
    }

    @Test
    void nothingLeavesUntilThePersonPressesSend_thenTheCardsWordsAndFilesDo() throws Exception {
        files.put(ADA, CHAT, "stock.csv", "item,count\nwasher,120\n".getBytes(StandardCharsets.UTF_8));
        CompletableFuture<JsonNode> call = call(Map.of("to", BOB, "text", "Stock is low", "files", List.of("stock.csv")));
        Entry.Confirmation card = card();

        assertThat(card.message().text()).isEqualTo("Stock is low");
        assertThat(card.message().personId()).isEqualTo(BOB);
        assertThat(card.message().files()).extracting(Entry.Confirmation.Attachment::name).containsExactly("stock.csv");
        assertThat(rooms.list(BOB, null, 10).rooms()).isEmpty();
        assertThat(rooms.list(ADA, null, 10).rooms()).isEmpty();
        assertThat(call).isNotDone();

        assertThat(press(BOB, card, Decision.APPROVE, null).accepted()).isFalse();
        assertThat(press(ADA, card, Decision.APPROVE, null).accepted()).isTrue();

        JsonNode result = call.get(10, TimeUnit.SECONDS);
        assertThat(result.at("/data/sent").asBoolean()).isTrue();
        assertThat(wordsSeenBy(BOB)).extracting(RoomsApi.Message::text).containsExactly("Stock is low");
        assertThat(result.at("/data/answer").asText()).contains("WaitFor", result.at("/data/roomId").asText());
        assertThat(wordsSeenBy(BOB).get(0).files()).extracting(RoomsApi.File::name).containsExactly("stock.csv");
        assertThat(last().message().result()).isEqualTo("sent");
    }

    @Test
    void theWordsThatGoAreTheOnesThePersonRewrote_andNamingTheAgentCallsNobody() throws Exception {
        CompletableFuture<JsonNode> call = call(Map.of("to", BOB, "text", "Draft"));
        Entry.Confirmation card = card();

        assertThat(press(ADA, card, Decision.APPROVE, "  ").code()).isEqualTo("confirmation.formInvalid");
        String rewritten = "@Quring " + "long ".repeat(2_000);
        assertThat(press(ADA, card, Decision.APPROVE, rewritten).accepted()).isTrue();

        assertThat(call.get(10, TimeUnit.SECONDS).at("/data/rewrittenByPerson").asText()).isEqualTo(rewritten);
        assertThat(wordsSeenBy(BOB)).singleElement().satisfies(m -> {
            assertThat(m.text()).isEqualTo(rewritten);
            assertThat(m.type()).isEqualTo("message");
            assertThat(m.workflowId()).isNull();
        });
        assertThat(last().message().text()).isEqualTo(rewritten);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'confirmation'",
                Integer.class)).isZero();
    }

    @Test
    void thePersonSeesOnTheCardWhomTheWordsTagAndTheSameTagGoes() throws Exception {
        CompletableFuture<JsonNode> call = call(Map.of("to", BOB, "text", "Ask @carol1"));
        Entry.Confirmation card = card();
        assertThat(card.message().text()).isEqualTo("Ask [@carol1](person:carol1)");

        assertThat(press(ADA, card, Decision.APPROVE, null).accepted()).isTrue();
        assertThat(call.get(10, TimeUnit.SECONDS).at("/data").has("rewrittenByPerson")).isFalse();
        assertThat(wordsSeenBy(BOB)).extracting(RoomsApi.Message::text).containsExactly("Ask [@carol1](person:carol1)");
        assertThat(rooms.list(CAROL, null, 10).rooms()).isEmpty();
    }

    @Test
    void aReplyShowsOnTheCardWhatItAnswers_andIsNotSentOnceThatIsTakenBack() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB), null)).id();
        String original = rooms.say(room, BOB, new RoomsApi.SayRequest("Can you come?\nAt ten", null, null)).messageId();

        CompletableFuture<JsonNode> call = call(Map.of("to", BOB, "text", "Yes", "replyTo", original));
        Entry.Confirmation card = card();
        assertThat(card.message().replyTo()).isEqualTo(new Entry.Confirmation.Original("bob1", "Can you come?", null));
        press(ADA, card, Decision.APPROVE, null);
        assertThat(call.get(10, TimeUnit.SECONDS).at("/data/sent").asBoolean()).isTrue();
        assertThat(last().message().replyTo()).isEqualTo(card.message().replyTo());
        assertThat(wordsSeenBy(BOB).get(1).replyTo().id()).isEqualTo(original);

        CompletableFuture<JsonNode> late = call(Map.of("to", BOB, "text", "Late", "replyTo", original));
        card = card();
        rooms.recall(room, BOB, original);
        press(ADA, card, Decision.APPROVE, null);
        assertThat(late.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isFalse();
        assertThat(wordsSeenBy(BOB)).extracting(RoomsApi.Message::text).doesNotContain("Late");

        assertThat(run(Map.of("to", CAROL, "text", "Hi", "replyTo", original)).at("/success").asBoolean()).isFalse();
        assertThat(cards).isEmpty();
    }

    @Test
    void decliningSendsNothingAndOpensNoRoom() throws Exception {
        CompletableFuture<JsonNode> call = call(Map.of("to", BOB, "text", "Draft"));

        assertThat(press(ADA, card(), Decision.REJECT, null).accepted()).isTrue();

        assertThat(call.get(10, TimeUnit.SECONDS).at("/error/code").asText()).isEqualTo("CONFIRMATION_REJECTED");
        assertThat(rooms.list(ADA, null, 10).rooms()).isEmpty();
        assertThat(rooms.list(BOB, null, 10).rooms()).isEmpty();
    }

    @Test
    void aRoomClosedToAgentsTakesNothing_evenWhenItWasClosedWhileTheCardWaited() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB), null)).id();
        CompletableFuture<JsonNode> call = call(Map.of("to", BOB, "text", "Late"));
        Entry.Confirmation card = card();
        rooms.agentAccess(room, BOB, false);

        assertThat(press(ADA, card, Decision.APPROVE, null).accepted()).isTrue();

        assertThat(call.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isFalse();
        assertThat(last().message().result()).isEqualTo("failed");
        assertThat(rooms.messages(room, BOB, null, 30).messages()).noneMatch(m -> "Late".equals(m.text()));

        assertThat(run(Map.of("to", BOB, "text", "again")).at("/success").asBoolean()).isFalse();
        assertThat(run(Map.of("room", room, "text", "again")).at("/success").asBoolean()).isFalse();
        assertThat(cards).isEmpty();
    }

    @Test
    void whereTheDeploymentClosesNewRoomsNoNewOneToOneIsWrittenIn() throws Exception {
        roomSettings.change(ADA, new RoomSettings.Change(null, null, null, false, null));

        assertThat(run(Map.of("to", BOB, "text", "hello")).at("/success").asBoolean()).isFalse();
        assertThat(cards).isEmpty();
        assertThat(rooms.list(ADA, null, 10).rooms()).isEmpty();
    }

    @Test
    void aGroupIsFoundByItsName_andAPersonOnlyByTheirWholeNameOrId() throws Exception {
        rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB, CAROL), "Planning"));
        CompletableFuture<JsonNode> call = call(Map.of("room", "planning", "text", "Tomorrow at ten"));
        Entry.Confirmation card = card();
        assertThat(card.message().kind()).isEqualTo("group");
        press(ADA, card, Decision.APPROVE, null);
        assertThat(call.get(10, TimeUnit.SECONDS).at("/data/sent").asBoolean()).isTrue();

        JsonNode partial = run(Map.of("to", "bob", "text", "hi"));
        assertThat(partial.at("/success").asBoolean()).isFalse();
        assertThat(partial.toString()).contains(BOB);
        assertThat(cards).isEmpty();
    }

    @Test
    void aRoomIsChangedOnlyOnThePersonsPress() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB, CAROL), "Planning")).id();
        rooms.say(room, ADA, new RoomsApi.SayRequest("Wrong room", List.of(), null));

        CompletableFuture<JsonNode> declined = edit(Map.of("operation", "recall", "room", "Planning"));
        press(ADA, card(), Decision.REJECT, null);
        assertThat(declined.get(10, TimeUnit.SECONDS).at("/error/code").asText()).isEqualTo("CONFIRMATION_REJECTED");
        assertThat(wordsSeenBy(BOB)).extracting(RoomsApi.Message::text).containsExactly("Wrong room");

        CompletableFuture<JsonNode> recalled = edit(Map.of("operation", "recall", "room", "Planning"));
        Entry.Confirmation card = card();
        assertThat(press(BOB, card, Decision.APPROVE, null).accepted()).isFalse();
        press(ADA, card, Decision.APPROVE, null);
        assertThat(recalled.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isTrue();
        assertThat(wordsSeenBy(BOB)).singleElement().satisfies(m -> assertThat(m.recalled()).isTrue());

        CompletableFuture<JsonNode> renamed = edit(Map.of("operation", "rename", "room", room, "title", "Stock"));
        press(ADA, card(), Decision.APPROVE, null);
        renamed.get(10, TimeUnit.SECONDS);
        assertThat(rooms.detail(room, BOB).title()).isEqualTo("Stock");
    }

    @Test
    void aRoomClosedToAgentsIsNotThereToChange() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB, CAROL), "Pay")).id();
        rooms.agentAccess(room, ADA, false);

        assertThat(edit(Map.of("operation", "leave", "room", room)).get(10, TimeUnit.SECONDS)
                .at("/success").asBoolean()).isFalse();
        assertThat(cards).isEmpty();
    }

    @Test
    void theCardShowsTheAnswerItWouldShareAndNothingIsSharedBeforeThePress() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB, CAROL), "Planning")).id();
        String turn = answeredOnlyToAda(room, "Three washers.");

        CompletableFuture<JsonNode> sharing = edit(Map.of("operation", "share_answer", "room", room,
                "workflowId", turn));
        Entry.Confirmation card = card();
        assertThat(card.toString()).contains("Three washers.");
        assertThat(rooms.messages(room, BOB, null, 30).messages()).noneMatch(m -> "Three washers.".equals(m.text()));
        press(ADA, card, Decision.APPROVE, null);
        assertThat(sharing.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isTrue();
        assertThat(rooms.messages(room, BOB, null, 30).messages()).anyMatch(m -> "Three washers.".equals(m.text()));

        assertThat(edit(Map.of("operation", "share_answer", "room", room, "workflowId", turn))
                .get(10, TimeUnit.SECONDS).at("/success").asBoolean()).as("already shared").isFalse();
        assertThat(cards).isEmpty();
    }

    @Test
    void aReactionIsPutOnAnAnswerOnlyAfterThePress_andOwnWordsTakeNone() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB, CAROL), "Planning")).id();
        String turn = answeredOnlyToAda(room, "Three washers.");

        CompletableFuture<JsonNode> reacting = edit(Map.of("operation", "react", "room", room, "messageId", "a-" + turn,
                "emoji", "thumbsup"));
        Entry.Confirmation card = card();
        assertThat(card.toString()).contains("Three washers.");
        assertThat(rooms.messages(room, ADA, null, 30).messages()).allMatch(m -> m.reactions() == null);
        press(ADA, card, Decision.APPROVE, null);
        assertThat(reacting.get(10, TimeUnit.SECONDS).at("/data/reacted").asText()).isEqualTo("thumbsup");
        assertThat(rooms.messages(room, ADA, null, 30).messages()).filteredOn(m -> m.reactions() != null).singleElement()
                .satisfies(m -> assertThat(m.id()).isEqualTo("a-" + turn));

        for (String id : List.of("u-" + turn, "no-such-message")) {
            assertThat(edit(Map.of("operation", "react", "room", room, "messageId", id, "emoji", "heart"))
                    .get(10, TimeUnit.SECONDS).at("/success").asBoolean()).as(id).isFalse();
        }
        assertThat(cards).isEmpty();
    }

    @Test
    void theCardShowsTheFilledSentenceOfTheAnswerItWouldShare_notItsMarker() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB, CAROL), "Planning")).id();
        String turn = answeredOnlyToAda(room, "Result: [[data_response:dr_1]]",
                new Entry.DataResponse("dr_1", "Sales were 120.", null, null));

        CompletableFuture<JsonNode> sharing = edit(Map.of("operation", "share_answer", "room", room,
                "workflowId", turn));
        Entry.Confirmation card = card();
        assertThat(card.toString()).contains("Result: Sales were 120.").doesNotContain("data_response");
        press(ADA, card, Decision.APPROVE, null);
        assertThat(sharing.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isTrue();
    }

    @Test
    void aOneToOneClosedToAgentsIsNotOpenedAgain_evenWhenItWasClosedWhileTheCardWaited() throws Exception {
        String room = rooms.open(ADA, "Ada", new RoomsApi.RoomOpenRequest(List.of(BOB), null)).id();
        CompletableFuture<JsonNode> late = edit(Map.of("operation", "create", "people", List.of(BOB)));
        Entry.Confirmation card = card();
        rooms.agentAccess(room, ADA, false);
        rooms.leave(room, ADA);
        press(ADA, card, Decision.APPROVE, null);
        assertThat(late.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isFalse();

        JsonNode refused = edit(Map.of("operation", "create", "people", List.of(BOB))).get(10, TimeUnit.SECONDS);
        assertThat(refused.at("/success").asBoolean()).isFalse();
        assertThat(refused.toString()).doesNotContain(room);
        assertThat(cards).isEmpty();
        assertThat(rooms.list(ADA, null, 10).rooms()).as("not brought back to the list").isEmpty();
    }

    @Test
    void whoManagesNoticeRoomsMayBeOneOfItsWriters_andTheCardShowsWhatChanges() throws Exception {
        long group = noticeGroup();
        CompletableFuture<JsonNode> made = edit(Map.of("operation", "notice_create", "title", "News", "group",
                "Everyone", "writers", List.of(ADA)));
        press(ADA, card(), Decision.APPROVE, null);
        String room = made.get(10, TimeUnit.SECONDS).at("/data/roomId").asText();
        assertThat(rooms.notices(ADA).rooms()).singleElement().satisfies(n -> {
            assertThat(n.groupId()).isEqualTo(String.valueOf(group));
            assertThat(n.writers()).extracting(RoomsApi.Person::id).containsExactly(ADA);
        });

        CompletableFuture<JsonNode> changed = edit(Map.of("operation", "notice_update", "room", room, "title",
                "Notices", "writers", List.of(ADA, BOB)));
        Entry.Confirmation card = card();
        assertThat(card.changes()).hasSize(2);
        assertThat(card.changes().get(0).from()).isEqualTo("News");
        assertThat(card.changes().get(0).to()).isEqualTo("Notices");
        assertThat(card.changes().get(1).from()).contains(ADA).doesNotContain(BOB);
        assertThat(card.changes().get(1).to()).contains(ADA, BOB);
        press(ADA, card, Decision.APPROVE, null);
        assertThat(changed.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isTrue();
        assertThat(rooms.notices(ADA).rooms().get(0).title()).isEqualTo("Notices");
    }

    @Test
    void aNoticeRoomClosedOrChangedWhileTheCardWaitedIsLeftAsItIs() throws Exception {
        long group = noticeGroup();
        String room = rooms.makeNotice(ADA, new RoomsApi.NoticeRoomInput("News", String.valueOf(group), List.of(BOB)))
                .id();

        CompletableFuture<JsonNode> stale = edit(Map.of("operation", "notice_update", "room", room, "title", "Mine"));
        Entry.Confirmation card = card();
        rooms.changeNotice(ADA, room, new RoomsApi.NoticeRoomInput("News", String.valueOf(group), List.of(CAROL)));
        press(ADA, card, Decision.APPROVE, null);
        assertThat(stale.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isFalse();

        CompletableFuture<JsonNode> closed = edit(Map.of("operation", "notice_update", "room", room, "title", "Mine"));
        card = card();
        rooms.noticeAgentAccess(ADA, room, false);
        press(ADA, card, Decision.APPROVE, null);
        assertThat(closed.get(10, TimeUnit.SECONDS).at("/success").asBoolean()).isFalse();

        assertThat(rooms.notices(ADA).rooms()).singleElement().satisfies(n -> {
            assertThat(n.title()).isEqualTo("News");
            assertThat(n.writers()).extracting(RoomsApi.Person::id).containsExactly(CAROL);
        });
    }

    private long noticeGroup() {
        TestPermissions.grant(jdbc, ADA, RoomPermissions.NOTICE_ROOM_MANAGE);
        long group = GroupRows.group(jdbc, "Everyone");
        List.of(ADA, BOB, CAROL).forEach(p -> GroupRows.member(jdbc, group, p));
        return group;
    }

    /** 방에서 Ada 가 에이전트를 불러 받은, 아직 공유하지 않은 답. */
    private String answeredOnlyToAda(String room, String answer, Entry... before) {
        String turn = "turn-" + System.nanoTime();
        roomStore.callable(room, "nativeloop", "Quring");
        WorkflowLog log = store.beginWorkflow(room, turn, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("u-" + turn, "@Quring count", false)));
        for (Entry entry : before) {
            log.emit(new OrchestratorEvent.EntryCompleted(turn, entry));
        }
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.AgentMessage("a-" + turn, answer)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.COMPLETED, null));
        return turn;
    }

    @Test
    void everyConversationOffersTheTool() {
        assertThat(offer("some-other-session").definitions()).extracting(d -> d.getName())
                .containsExactly(SendRoomMessageTool.NAME, EditRoomTool.NAME);
    }

    private SessionTools.Offer offer(String sessionId) {
        return new RoomMessageTools(SessionService.SessionToolset.NONE, rooms, sessions, accounts)
                .offer(sessionId, ADA, ZoneId.of("Asia/Seoul"));
    }

    private JsonNode run(Map<String, Object> arguments) throws Exception {
        return call(arguments).get(10, TimeUnit.SECONDS);
    }

    private CompletableFuture<JsonNode> call(Map<String, Object> arguments) {
        return call(0, SendRoomMessageTool.NAME, arguments);
    }

    private CompletableFuture<JsonNode> edit(Map<String, Object> arguments) {
        return call(1, EditRoomTool.NAME, arguments);
    }

    private CompletableFuture<JsonNode> call(int index, String name, Map<String, Object> arguments) {
        ToolGate gate = relay.gate(ADA, CHAT, null);
        ToolHandler tool = offer(CHAT).handlers(() -> Set.of(), gate).get(index);
        WorkflowControl control = new WorkflowControl("turn-1", event -> {
            if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                cards.add(c);
            } else if (event instanceof OrchestratorEvent.EntryCompleted c
                    && c.entry() instanceof Entry.Confirmation done) {
                ended = done;
            }
        });
        lastCall = InEnglish.async(() -> {
            try {
                return json.readTree(tool.execute(control, "t-" + System.nanoTime(), name, arguments));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        return lastCall;
    }

    private Entry.Confirmation card() throws InterruptedException {
        Entry.Confirmation card = cards.poll(10, TimeUnit.SECONDS);
        assertThat(card).as(String.valueOf(lastCall.getNow(null))).isNotNull();
        return card;
    }

    private Entry.Confirmation last() {
        return ended;
    }

    private DecisionResult press(String who, Entry.Confirmation card, Decision decision, String text) {
        return relay.decide(card.id(), decision, who, CardSecrets.NONE, Map.of(), text);
    }

    private List<RoomsApi.Message> wordsSeenBy(String person) {
        String room = rooms.list(person, null, 10).rooms().get(0).id();
        return rooms.messages(room, person, null, 30).messages().stream().filter(m -> !"event".equals(m.type()))
                .toList();
    }

    private static Path tempRoot() {
        try {
            return Files.createTempDirectory("send-room-message-test");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
