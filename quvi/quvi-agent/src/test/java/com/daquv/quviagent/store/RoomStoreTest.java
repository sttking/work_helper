package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.store.RoomStore.Change;
import com.daquv.quviagent.store.RoomStore.Item;
import com.daquv.quviagent.store.RoomStore.Kind;
import com.daquv.quviagent.store.RoomStore.Room;
import com.daquv.quviagent.store.SessionStore.Member;
import com.daquv.quviagent.store.SessionStore.ToCheck;
import com.daquv.quviagent.support.PersonTags;

/**
 * boundary — the rooms people talk in live in the one DB: two people have one 1:1 however many instances open it at once,
 * and what one instance says, reads, edits or recalls stands at another at once, unread counts included.
 *
 * Rule: MSG-I1, MSG-I7, MSG-I9, MSG-I21, RD-I12, CVL-I15
 */
@SpringBootTest
class RoomStoreTest {

    private static final Member ADA = new Member("ada", Member.PERSON, "Ada", 0);
    private static final Member BOB = new Member("bob", Member.PERSON, "Bob", 0);
    private static final Member CLEO = new Member("cleo", Member.PERSON, "Cleo", 0);

    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private QuringEventRepository events;
    @Autowired
    private QuringGenerationRepository generations;
    @Autowired
    private QuringRoomFileRepository files;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private DbSessionStore storeA;
    private RoomStore a;
    private RoomStore b;

    @BeforeEach
    void instances() {
        for (String t : List.of("quring_room_file", "quring_text_store", "quring_node", "quring_event",
                "quring_session_member", "quring_generation", "quring_workflow", "quring_session")) {
            jdbc.update("DELETE FROM " + t);
        }
        storeA = store("a");
        a = rooms(storeA);
        b = rooms(store("b"));
    }

    private DbSessionStore store(String name) {
        return store(name, Clock.systemUTC());
    }

    private DbSessionStore store(String name, Clock clock) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, transactionManager,
                clock, new AgentInstance(name, "boot-" + name));
    }

    private RoomStore rooms(DbSessionStore store) {
        return new RoomStore(store, sessions, members, workflows, events, files, texts, transactionManager);
    }

    @Test
    void twoPeopleOpeningTheir1To1AtOnceOnTwoInstancesGetOneRoom() throws Exception {
        for (int round = 0; round < 10; round++) {
            Member one = person();
            Member two = person();
            Set<String> ids = Set.copyOf(together(() -> a.openDirect(one, two, true),
                    () -> b.openDirect(two, one, true)));

            assertThat(ids).hasSize(1);
            assertThat(count("quring_session_member WHERE session_id = '" + ids.iterator().next() + "'")).isEqualTo(2);
        }
        assertThat(count("quring_session")).isEqualTo(10);
    }

    @Test
    void wordsSaidAtOnceOnTwoInstancesAllStandInOneOrder() throws Exception {
        String room = a.openGroup(ADA, List.of(BOB), null, true);
        together(() -> sayMany(a, room, "ada"), () -> sayMany(b, room, "bob"));

        List<Item> said = words(a, room, "ada");
        assertThat(said).hasSize(20).extracting(Item::seq).doesNotHaveDuplicates().isSorted();
        assertThat(words(b, room, "bob")).extracting(Item::id).isEqualTo(said.stream().map(Item::id).toList());
    }

    private Integer sayMany(RoomStore store, String room, String person) {
        for (int i = 0; i < 10; i++) {
            assertThat(store.say(room, person, person + " " + i, List.of())).isPresent();
        }
        return 10;
    }

    @Test
    void whatIsReadAtOneInstanceIsReadAtAnotherAndTheMarkNeverGoesBack() {
        String room = a.openDirect(ADA, BOB, true);
        assertThat(b.list("bob", null, 10)).as("an empty 1:1 is not on the other's list").isEmpty();
        String first = a.say(room, "ada", "one", List.of()).orElseThrow();
        a.say(room, "ada", "two", List.of());

        assertThat(b.list("bob", null, 10)).extracting(Room::unread).containsExactly(2L);
        assertThat(a.find(room, "ada").orElseThrow().unread()).as("own words are read").isZero();
        assertThat(b.read(room, "bob", first)).isTrue();
        assertThat(a.find(room, "bob").orElseThrow().unread()).isEqualTo(1);
        assertThat(b.read(room, "bob", null)).isTrue();
        assertThat(b.read(room, "bob", first)).isTrue();
        assertThat(a.find(room, "bob").orElseThrow().unread()).isZero();
        assertThat(a.marks(room)).filteredOn(m -> m.personId().equals("bob"))
                .noneMatch(m -> words(a, room, "ada").stream().anyMatch(i -> m.waits(i.seq())));
    }

    @Test
    void anEditedMessageKeepsItsPlaceAndARecalledOneLeavesNeitherWordsNorFiles() {
        String room = a.openDirect(ADA, BOB, true);
        String file = a.addFile(room, "ada", "plan.pdf", 10).id();
        String first = a.say(room, "ada", "the plan", List.of(file)).orElseThrow();
        String second = b.say(room, "bob", "thanks", List.of()).orElseThrow();
        assertThat(b.file(room, "bob", file)).isPresent();
        assertThat(a.say(room, "ada", "again", List.of(file))).as("a file is sent once").isEmpty();

        assertThat(b.edit(room, "bob", first, "not mine")).isEqualTo(Change.NOT_YOURS);
        assertThat(a.edit(room, "ada", first, "the new plan")).isEqualTo(Change.DONE);
        assertThat(words(b, room, "bob")).extracting(Item::text).containsExactly("the new plan", "thanks");
        assertThat(words(b, room, "bob").get(0).editedAt()).isNotNull();
        assertThat(words(b, room, "bob").get(0).files()).hasSize(1);

        List<RoomStore.StoredFile> detached = new ArrayList<>();
        assertThat(a.recall(room, "ada", first, detached)).isEqualTo(Change.DONE);
        assertThat(detached).extracting(RoomStore.StoredFile::id).containsExactly(file);
        assertThat(words(b, room, "bob")).extracting(Item::id).containsExactly(first, second);
        assertThat(words(b, room, "bob").get(0)).satisfies(i -> {
            assertThat(i.recalled()).isTrue();
            assertThat(i.text()).isEmpty();
            assertThat(i.files()).isEmpty();
        });
        assertThat(b.file(room, "bob", file)).isEmpty();
        assertThat(a.edit(room, "ada", first, "back")).isEqualTo(Change.RECALLED);
        assertThat(jdbc.queryForList("SELECT content FROM quring_text_store", String.class).toString())
                .doesNotContain("plan");
    }

    @Test
    void searchFindsOnlyWordsOfTheRoomsThePersonIsInIgnoringCaseAndReadsWildcardsAsWritten() {
        String room = a.openDirect(ADA, BOB, true);
        String other = a.openDirect(BOB, CLEO, true);
        a.say(room, "ada", "Budget is 100% done", List.of());
        a.say(room, "ada", "Budget is 1000 done", List.of());
        a.say(other, "bob", "Budget 100% secret", List.of());

        assertThat(b.search("ada", List.of("budget", "100%"), true, 10, 1000)).extracting(Item::text)
                .containsExactly("Budget is 100% done");
        assertThat(b.search("bob", List.of("100%"), true, 10, 1000)).hasSize(2);

        a.agentsRead(other, "bob", false);
        assertThat(b.search("bob", List.of("100%"), false, 10, 1000)).as("a closed room is not in the agents' way")
                .extracting(Item::roomId).containsExactly(room);
    }

    @Test
    void someoneInvitedLaterReadsWhatWasSaidButHasNothingUnreadFromBefore() {
        String room = a.openGroup(ADA, List.of(BOB), "Launch", true);
        a.say(room, "ada", "before", List.of());
        assertThat(a.addPeople(room, "ada", List.of(CLEO, BOB))).containsExactly("cleo");
        assertThat(b.find(room, "cleo").orElseThrow().unread()).isZero();
        assertThat(words(b, room, "cleo")).extracting(Item::text).containsExactly("before");
        a.say(room, "ada", "after", List.of());
        assertThat(b.find(room, "cleo").orElseThrow().unread()).isEqualTo(1);

        assertThat(a.leave(room, "cleo")).isTrue();
        assertThat(b.find(room, "cleo")).isEmpty();
        assertThat(b.page(room, "cleo", null, 10)).isEmpty();
        assertThat(b.search("cleo", List.of("after"), true, 10, 1000)).isEmpty();
    }

    @Test
    void roomsStayOutOfTheListOfSessions() {
        String room = a.openDirect(ADA, BOB, true);
        a.say(room, "bob", "hi", List.of());
        String session = "s-" + UUID.randomUUID();
        storeA.open(session, null, "nativeloop", "ada");

        assertThat(storeA.list("ada", null, null, 10)).extracting(SessionStore.SessionInfo::id).containsExactly(session);
        assertThat(a.list("ada", null, 10)).extracting(Room::id).containsExactly(room);
        assertThat(a.find(session, "ada")).isEmpty();
    }

    @Test
    void aNoticeRoomIsReadOnlyWhileTheGroupHoldsThePersonWhateverItsRowsSay() {
        Set<String> group = new HashSet<>(Set.of("ada", "bob"));
        a.audience((groupId, person) -> groupId == 7L && group.contains(person));
        String room = a.openNotice("ada", "Company", 7L, true);
        a.sync(room, Map.of("ada", "Ada", "bob", "Bob"), Set.of("ada"));
        a.say(room, "ada", "hello all", List.of());

        assertThat(a.find(room, "bob").orElseThrow()).satisfies(r -> {
            assertThat(r.kind()).isEqualTo(Kind.NOTICE);
            assertThat(r.writer()).isFalse();
            assertThat(r.size()).isEqualTo(2);
            assertThat(r.unread()).isEqualTo(1);
        });
        group.remove("bob");
        assertThat(a.find(room, "bob")).as("before the rows are matched").isEmpty();
        assertThat(a.search("bob", List.of("hello"), true, 10, 1000)).isEmpty();
        assertThat(a.sync(room, Map.of("ada", "Ada"), null)).isTrue();
        assertThat(a.sync(room, Map.of("ada", "Ada"), null)).as("nothing left to match").isFalse();
        assertThat(a.find(room, "ada").orElseThrow().writer()).isTrue();
    }

    // ===== 확인할 메시지 =====

    @Test
    void aRoomIsToBeCheckedWhileAnothersWordsInItAreUnreadAndLeavesWhenTheyAreReadOrTakenBack() throws Exception {
        DbSessionStore storeB = store("b");
        String room = a.openDirect(ADA, BOB, true);
        assertThat(toCheck(storeB, "bob")).as("a 1:1 nothing was said in").isEmpty();
        String first = a.say(room, "ada", "one", List.of()).orElseThrow();
        a.say(room, "ada", "two", List.of());

        assertThat(storeB.toCheck("bob")).singleElement().satisfies(c -> {
            assertThat(c.session().id()).isEqualTo(room);
            assertThat(c.session().room()).isTrue();
            assertThat(c.why()).isEqualTo(ToCheck.Why.WORDS);
        });
        assertThat(toCheck(storeB, "ada")).as("the one who spoke").isEmpty();
        a.read(room, "bob", first);
        assertThat(toCheck(storeB, "bob")).as("one is still unread").containsExactly(room);
        a.read(room, "bob", null);
        assertThat(toCheck(storeB, "bob")).isEmpty();

        String third = a.say(room, "ada", "three", List.of()).orElseThrow();
        assertThat(toCheck(storeB, "bob")).containsExactly(room);
        a.recall(room, "ada", third, new ArrayList<>());
        assertThat(toCheck(storeB, "bob")).as("nothing is left to read").isEmpty();

        a.hide(room, "bob");
        a.say(room, "ada", "four", List.of());
        assertThat(toCheck(storeB, "bob")).as("a removed 1:1 comes back with new words").containsExactly(room);
        assertThat(a.findAll(List.of(room, "r-nowhere"), "bob")).extracting(Room::id).containsExactly(room);
        assertThat(a.findAll(List.of(room), "cleo")).as("not a room of hers").isEmpty();
    }

    @Test
    void someoneInvitedLaterAndSomeoneOutOfTheGroupHaveNothingToCheck() {
        String room = a.openGroup(ADA, List.of(BOB), null, true);
        a.say(room, "ada", "before", List.of());
        a.addPeople(room, "ada", List.of(CLEO));
        assertThat(toCheck(storeA, "cleo")).isEmpty();
        assertThat(toCheck(storeA, "bob")).containsExactly(room);
        a.leave(room, "bob");
        assertThat(toCheck(storeA, "bob")).isEmpty();

        Set<String> group = new HashSet<>(Set.of("ada", "bob"));
        a.audience((groupId, person) -> group.contains(person));
        String notice = a.openNotice("ada", "Company", 7L, true);
        a.sync(notice, Map.of("ada", "Ada", "bob", "Bob"), Set.of("ada"));
        a.say(notice, "ada", "hello all", List.of());
        assertThat(toCheck(storeA, "bob")).containsExactly(notice);
        group.remove("bob");
        assertThat(toCheck(storeA, "bob")).as("before the rows are matched").isEmpty();
    }

    @Test
    void aQuestionInARoomWaitsOnTheOneWhoAskedAndASharedAnswerIsToBeCheckedByTheOthers() throws Exception {
        String room = a.openDirect(ADA, BOB, true);
        a.say(room, "bob", "how many?", List.of());
        a.read(room, "ada", null);
        a.callable(room, "nativeloop", "Quring");
        assertThat(a.beforeRunningTurn(room, "ada")).as("nothing runs").isEmpty();

        String turn = "turn-" + UUID.randomUUID();
        WorkflowLog log = storeA.beginWorkflow(room, turn, "ada", e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("u-" + turn, "@Quring count", false)));
        Entry.Question question = new Entry.Question("q-" + turn, "Which month?", List.of(), true);
        log.emit(new OrchestratorEvent.EntryStarted(turn, question));

        assertThat(storeA.toCheck("ada")).extracting(ToCheck::why).containsExactly(ToCheck.Why.WAITING);
        assertThat(storeA.toCheck("bob")).extracting(ToCheck::why).containsExactly(ToCheck.Why.WORDS);
        assertThat(a.beforeRunningTurn(room, "bob")).as("another person's turn").isEmpty();
        SessionStore.Attachment from = storeA.attach(room, "ada", a.beforeRunningTurn(room, "ada").orElseThrow(), e -> {
        });
        from.detach().run();
        assertThat(from.replay()).as("the turn from its start, and nothing before it").isNotEmpty()
                .allSatisfy(e -> assertThat(e.event().workflowId()).isEqualTo(turn));

        log.emit(new OrchestratorEvent.EntryCompleted(turn, question.answered("March")));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.AgentMessage("a-" + turn, "three")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.COMPLETED, null));
        assertThat(toCheck(storeA, "ada")).as("the answer to one's own question").isEmpty();
        assertThat(words(a, room, "ada")).last().extracting(Item::askerOnly).isEqualTo(true);
        a.read(room, "bob", null);
        later();
        assertThat(toCheck(storeA, "bob")).isEmpty();

        storeA.share(room, turn, "ada");
        assertThat(toCheck(storeA, "bob")).containsExactly(room);
        assertThat(words(a, room, "bob")).last().satisfies(i -> {
            assertThat(i.text()).isEqualTo("three");
            assertThat(i.askerOnly()).isFalse();
        });
        // 초로 반올림하는 DBMS 에서는 방금 공유한 때가 지금보다 뒤로 적힌다 — 시계가 그만큼 늦은 인스턴스로 읽는다.
        rooms(store("late", Clock.offset(Clock.systemUTC(), Duration.ofMillis(-900)))).read(room, "bob", null);
        assertThat(toCheck(storeA, "bob")).isEmpty();
    }

    @Test
    void wordsAddedToARunningTurnAreANewMessageToWhoeverReadTheWordsThatOpenedIt() {
        String room = a.openDirect(ADA, BOB, true);
        a.callable(room, "nativeloop", "Quring");
        String turn = "turn-" + UUID.randomUUID();
        WorkflowLog log = storeA.beginWorkflow(room, turn, "ada", e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("u1", "@Quring count", false)));
        b.read(room, "bob", "u1");
        String between = b.say(room, "bob", "me too", List.of()).orElseThrow();
        assertThat(toCheck(storeA, "bob")).isEmpty();

        Entry.UserMessage added = new Entry.UserMessage("u2", "by month, " + PersonTags.of("bob", "Bob", null), true);
        log.emit(new OrchestratorEvent.EntryStarted(turn, added));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, added));

        assertThat(b.find(room, "bob").orElseThrow().unread()).isEqualTo(1);
        assertThat(a.find(room, "ada").orElseThrow().unread()).as("only what the other said").isEqualTo(1);
        assertThat(store("b").toCheck("bob")).singleElement().extracting(ToCheck::tagged).isEqualTo(true);
        assertThat(words(b, room, "bob")).extracting(Item::id).containsExactly("u1", between, "u2");
        assertThat(b.lastWords(List.of(room), "bob").get(room).id()).isEqualTo("u2");
        assertThat(b.othersAfter(room, "bob", 0, 10).orElseThrow()).extracting(Item::id).containsExactly("u1", "u2");
        assertThat(b.search("bob", List.of("month"), true, 10, 1000)).extracting(Item::id).containsExactly("u2");
        assertThat(waiting(room, "bob")).containsExactly("u2");

        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.AgentMessage("a1", "three")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.COMPLETED, null));
        storeA.share(room, turn, "ada");
        assertThat(words(b, room, "bob")).extracting(Item::id).containsExactly("u1", between, "u2", "a1");

        b.read(room, "bob", "a1");
        assertThat(b.find(room, "bob").orElseThrow().unread()).as("the last thing shown was read").isZero();
        assertThat(waiting(room, "bob")).isEmpty();
    }

    @Test
    void whatTheAppPutInIsReadByTheOneItIsForAlone_whetherItOpensATurnJoinsOneOrStaysAsWords() {
        String notice = OpenableAddresses.appNotice() + "\nuptime: up 3 days";
        String room = a.openDirect(ADA, BOB, true);
        String before = a.say(room, "ada", "hello", List.of()).orElseThrow();
        b.read(room, "bob", null);
        a.callable(room, "nativeloop", "Quring");

        String posted = storeA.recordPersonMessage(room, "ada", notice).id();
        String turn = "turn-" + UUID.randomUUID();
        WorkflowLog log = storeA.beginWorkflow(room, turn, "ada", e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("n1", notice, false)));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("n2", notice, true)));

        assertThat(words(a, room, "ada")).extracting(Item::id).containsExactly(before, posted, "n1", "n2");
        assertThat(words(b, room, "bob")).extracting(Item::id).containsExactly(before);
        assertThat(b.find(room, "bob").orElseThrow().unread()).isZero();
        assertThat(toCheck(storeA, "bob")).isEmpty();
        assertThat(b.lastWords(List.of(room), "bob").get(room).id()).isEqualTo(before);
        assertThat(b.othersAfter(room, "bob", 0, 10).orElseThrow()).extracting(Item::id).containsExactly(before);
        assertThat(b.search("bob", List.of("uptime"), true, 10, 1000)).isEmpty();
        assertThat(a.edit(room, "ada", posted, "edited")).isEqualTo(Change.DONE);
        assertThat(words(b, room, "bob")).as("an edit opens nothing").extracting(Item::id).containsExactly(before);

        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.AgentMessage("a1", "it is up")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.COMPLETED, null));
        storeA.share(room, turn, "ada");
        assertThat(words(b, room, "bob")).as("the answer, not what the app put in").extracting(Item::id)
                .containsExactly(before, "a1");
        assertThat(b.lastWords(List.of(room), "bob").get(room).id()).isEqualTo("a1");
    }

    private List<String> waiting(String room, String person) {
        return a.marks(room).stream().filter(m -> m.personId().equals(person)).flatMap(m -> words(a, room, "ada").stream()
                .filter(i -> "ada".equals(i.authorId()) && !i.agent() && m.waits(i.seq()))).map(Item::id).toList();
    }

    /** 다음 일이 앞의 읽음 표시보다 나중으로 저장될 만큼 기다린다. */
    void later() throws InterruptedException {
        Thread.sleep(5);
    }

    private static List<String> toCheck(DbSessionStore store, String person) {
        return store.toCheck(person).stream().map(c -> c.session().id()).toList();
    }

    // ===== 도움 =====

    private static List<Item> words(RoomStore store, String room, String person) {
        return store.page(room, person, null, 50).orElseThrow().items().stream().filter(i -> i.note() == null).toList();
    }

    private static Member person() {
        String id = "p" + UUID.randomUUID().toString().substring(0, 12);
        return new Member(id, Member.PERSON, id, 0);
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + from, Integer.class);
    }

    @SafeVarargs
    private static <V> List<V> together(Callable<V>... works) throws Exception {
        CyclicBarrier start = new CyclicBarrier(works.length);
        ExecutorService pool = Executors.newFixedThreadPool(works.length);
        try {
            List<Future<V>> running = new ArrayList<>();
            for (Callable<V> work : works) {
                running.add(pool.submit(() -> {
                    start.await();
                    return work.call();
                }));
            }
            List<V> out = new ArrayList<>();
            for (Future<V> f : running) {
                out.add(f.get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRoomOfAKindOfANewerVersionIsNotOpenedAndHidesNoOtherRoom() {
        String known = a.openGroup(ADA, List.of(BOB), "known", true);
        String later = a.openGroup(ADA, List.of(BOB), "later", true);
        a.say(known, "ada", "one", List.of());
        a.say(later, "ada", "two", List.of());
        jdbc.update("UPDATE quring_session SET room_kind = 'later' WHERE session_id = ?", later);

        assertThat(a.list("ada", null, 10)).extracting(Room::id).containsExactly(known);
        assertThat(a.find(later, "ada")).isEmpty();
    }
}
