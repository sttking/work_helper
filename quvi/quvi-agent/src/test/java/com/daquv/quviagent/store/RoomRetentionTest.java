package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.store.RoomStore.Item;
import com.daquv.quviagent.store.RoomStore.Kind;
import com.daquv.quviagent.store.SessionStore.Member;

/**
 * invariant — words between people are kept forever until a period is set for that kind of room; then only the words older
 * than it go, with their files, while the room, its newer words and the other kinds stay. The conversation retention period
 * never deletes a room, and words said after a purge still arrive unread.
 *
 * Rule: MSG-I2, TR-C5
 */
@SpringBootTest
class RoomRetentionTest {

    private static final Member ADA = new Member("ada", Member.PERSON, "Ada", 0);
    private static final Member BOB = new Member("bob", Member.PERSON, "Bob", 0);
    private static final Member CLEO = new Member("cleo", Member.PERSON, "Cleo", 0);

    @PersistenceContext
    private EntityManager em;
    @Autowired
    private RoomStore rooms;
    @Autowired
    private DbSessionStore store;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private AuditLog audit;
    @Autowired
    private JdbcTemplate jdbc;

    private final Map<Kind, Integer> days = new EnumMap<>(Kind.class);
    private final List<String> deletedBytes = new ArrayList<>();
    private RoomRetention retention;

    @BeforeEach
    void clean() {
        for (String t : List.of("quring_room_file", "quring_text_store", "quring_node", "quring_event",
                "quring_session_member", "quring_generation", "quring_workflow", "quring_session", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        days.clear();
        deletedBytes.clear();
        retention = new RoomRetention(em, rooms, audit, transactionManager, Clock.systemUTC(),
                kind -> days.getOrDefault(kind, 0), (room, file) -> deletedBytes.add(file), Duration.ZERO, Duration.ZERO);
    }

    @Test
    void nothingBetweenPeopleIsDeletedUntilAPeriodIsSetNotEvenByTheConversationPeriod() {
        String room = rooms.openDirect(ADA, BOB, true);
        rooms.say(room, "ada", "long ago", List.of());
        age(4000);

        assertThat(retention.sweep()).isZero();
        new ConversationRetention(em, audit, transactionManager, Clock.systemUTC(), () -> 1, Duration.ZERO,
                Duration.ZERO).sweep();

        assertThat(texts(room, "bob")).containsExactly("long ago");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log", Integer.class)).isZero();
    }

    @Test
    void onlyWordsOlderThanThePeriodOfTheirKindGoWithTheirFiles() {
        String direct = rooms.openDirect(ADA, BOB, true);
        String group = rooms.openGroup(ADA, List.of(BOB, CLEO), "Launch", true);
        String file = rooms.addFile(direct, "ada", "plan.pdf", 10).id();
        rooms.say(direct, "ada", "old with file", List.of(file));
        rooms.say(group, "ada", "old in a group", List.of());
        age(40);
        rooms.say(direct, "ada", "new", List.of());
        days.put(Kind.DIRECT, 30);

        assertThat(retention.sweep()).isEqualTo(1);

        assertThat(texts(direct, "bob")).containsExactly("new");
        assertThat(texts(group, "bob")).containsExactly("old in a group");
        assertThat(deletedBytes).containsExactly(file);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_room_file", Integer.class)).isZero();
        assertThat(rooms.find(direct, "bob").orElseThrow().unread()).isEqualTo(1);
        assertThat(jdbc.query("SELECT actor, verb, target FROM quring_audit_log",
                (rs, i) -> rs.getString(1) + " " + rs.getString(2) + " " + rs.getString(3)))
                .containsExactly("room-retention CONVERSATION_PURGE rooms:direct.messages:1");
    }

    @Test
    void wordsSaidAfterEverythingWasDeletedStillArriveUnreadAndTheRoomStays() {
        String room = rooms.openDirect(ADA, BOB, true);
        rooms.say(room, "ada", "one", List.of());
        rooms.say(room, "ada", "two", List.of());
        rooms.read(room, "bob", null);
        age(40);
        days.put(Kind.DIRECT, 30);
        assertThat(retention.sweep()).isEqualTo(2);
        assertThat(texts(room, "bob")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class)).isZero();
        assertThat(retention.sweep()).as("nothing is deleted twice").isZero();

        rooms.say(room, "ada", "three", List.of());

        assertThat(rooms.find(room, "bob").orElseThrow().unread()).isEqualTo(1);
        assertThat(texts(room, "bob")).containsExactly("three");
    }

    @Test
    void wordsAddedToATurnGoWithItAndWordsSaidAfterThatStillArriveUnread() {
        String room = rooms.openDirect(ADA, BOB, true);
        String turn = "turn-" + UUID.randomUUID();
        WorkflowLog log = store.beginWorkflow(room, turn, "ada", e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("u1", "count", false)));
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("u2", "by month", true)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.COMPLETED, null));
        rooms.read(room, "bob", null);
        age(40);
        days.put(Kind.DIRECT, 30);

        assertThat(retention.sweep()).isEqualTo(1);
        assertThat(texts(room, "bob")).isEmpty();
        assertThat(rooms.find(room, "bob").orElseThrow().unread()).isZero();

        rooms.say(room, "ada", "three", List.of());
        assertThat(rooms.find(room, "bob").orElseThrow().unread()).isEqualTo(1);
    }

    @Test
    void aReplyOutlivesItsOriginalAndSaysOnlyThatItIsGone() {
        String room = rooms.openDirect(ADA, BOB, true);
        String original = rooms.say(room, "ada", "lunch?", List.of()).orElseThrow();
        age(40);
        rooms.say(room, "bob", "yes", List.of(), original);
        days.put(Kind.DIRECT, 30);
        assertThat(retention.sweep()).isEqualTo(1);

        assertThat(rooms.page(room, "ada", null, 10).orElseThrow().items()).singleElement().satisfies(i ->
                assertThat(i.quote()).isEqualTo(new RoomStore.Quote(original, null, null, 0, true)));
    }

    @Test
    void aFileNeverSentIsClearedAfterADayAndASentOneStays() {
        String room = rooms.openDirect(ADA, BOB, true);
        String sent = rooms.addFile(room, "ada", "sent.pdf", 1).id();
        rooms.say(room, "ada", "", List.of(sent));
        String unsent = rooms.addFile(room, "ada", "unsent.pdf", 1).id();
        jdbc.update("UPDATE quring_room_file SET created_at = ?", at(2));
        String justUploaded = rooms.addFile(room, "ada", "now.pdf", 1).id();

        retention.sweep();

        assertThat(deletedBytes).containsExactly(unsent);
        assertThat(jdbc.queryForList("SELECT file_id FROM quring_room_file", String.class))
                .containsExactlyInAnyOrder(sent, justUploaded);
    }

    private List<String> texts(String room, String person) {
        return rooms.page(room, person, null, 50).orElseThrow().items().stream().filter(i -> i.note() == null)
                .map(Item::text).toList();
    }

    private void age(int daysAgo) {
        LocalDateTime at = at(daysAgo);
        jdbc.update("UPDATE quring_workflow SET workflow_start = ?, workflow_end = ?", at, at);
        jdbc.update("UPDATE quring_session SET session_start = ?, updated_at = ?", at, at);
        jdbc.update("UPDATE quring_event SET created_at = ?", at);
        jdbc.update("UPDATE quring_session_member SET joined_at = ?", at);
    }

    private static LocalDateTime at(int daysAgo) {
        return LocalDateTime.now(ZoneOffset.UTC).minusDays(daysAgo);
    }
}
