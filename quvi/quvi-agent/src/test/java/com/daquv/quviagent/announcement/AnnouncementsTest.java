package com.daquv.quviagent.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.AnnouncementsApi.Announcement;
import com.daquv.quviagent.contract.AnnouncementsApi.AnnouncementGroup;
import com.daquv.quviagent.contract.AnnouncementsApi.AnnouncementItem;
import com.daquv.quviagent.contract.AnnouncementsApi.AnnouncementRow;
import com.daquv.quviagent.contract.AnnouncementsApi.UpdateNote;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.store.LongTexts;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — Announcements' spans never overlap, so at most one stands on the banner; Announcements of a group collected
 * in the update history escape the retention cap, and only those already up are in the history. An unreadable stored list
 * reads as none, but a save over it is refused and leaves it as it was. A scheduled Announcement goes up the moment its
 * start passes, and from then its start cannot be changed. An Announcement of a removed group stays, and joins no group
 * made later.
 * property — the banner read does not re-read the store within the cache TTL (a deployment with none included); another
 * instance's save shows once the TTL passes; the saving instance sees its own save at once.
 *
 * Rule: ANN-I1, ANN-I2, ANN-I3
 */
@SpringBootTest
class AnnouncementsTest {

    @Autowired
    private LongTexts texts;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private ObjectProvider<LeaseService> leases;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private JdbcTemplate jdbc;

    private final long[] nanos = {0};
    private Announcements service;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'announcement'");
        // 공유 bean 의 시계·캐시를 건드리면 같은 context 의 다른 시험이 흔들린다 — 시험마다 제 instance 를 쓴다.
        service = instance();
    }

    private Announcements instance() {
        Announcements created = new Announcements(texts, json, leases, transactions);
        created.nanoClock = () -> nanos[0];
        return created;
    }

    private static String in(long seconds) {
        return Instant.now().plusSeconds(seconds).toString();
    }

    private void advanceMillis(long millis) {
        nanos[0] += TimeUnit.MILLISECONDS.toNanos(millis);
    }

    private void store(String field, String text) {
        new TransactionTemplate(transactions).executeWithoutResult(
                s -> texts.write(Announcements.TEXT_TYPE, Announcements.ENTITY_ID, field, text));
    }

    private String stored(String field) {
        return texts.read(Announcements.TEXT_TYPE, Announcements.ENTITY_ID, field);
    }

    @Test
    void overlappingAnnouncement_isRejectedAndNothingIsWritten() {
        service.create(null, "info", "up until taken down", null, null, "alice");

        assertThatThrownBy(() -> service.create(null, "info", "later", in(3600), in(7200), "bob"))
                .isInstanceOf(Announcements.Rejected.class)
                .hasMessageContaining("Overlaps announcement #1");
        assertThat(service.rows()).hasSize(1);
    }

    @Test
    void scheduledAnnouncement_isNotUpUntilItsStart() {
        service.create(null, "info", "now", null, in(3600), "alice");
        service.create(null, "warning", "tonight", in(3600), in(7200), "alice");

        assertThat(service.current().message()).isEqualTo("now");
        assertThat(service.rows()).extracting(AnnouncementRow::status).containsExactly("scheduled", "live");
    }

    @Test
    void takingDown_endsItNowAndFreesTheTime() {
        AnnouncementItem item = service.create(null, "info", "first", null, null, "alice");

        service.end(item.id(), "bob");

        assertThat(service.current()).isNull();
        assertThat(service.rows().get(0).item().endedBy()).isEqualTo("bob");
        service.create(null, "info", "second", null, null, "bob");
        assertThat(service.current().message()).isEqualTo("second");
    }

    @Test
    void endedAnnouncement_cannotBeEdited() {
        AnnouncementItem item = service.create(null, "info", "first", null, null, "alice");
        service.end(item.id(), "alice");

        assertThatThrownBy(() -> service.update(item.id(), null, "info", "changed", null, null, "alice"))
                .isInstanceOf(Announcements.Rejected.class);
    }

    @Test
    void endedAnnouncements_keepOnlyTheLimit_exceptThoseCollectedInUpdates() {
        AnnouncementGroup updates = service.createGroup("Update", "v", true, "alice");
        AnnouncementItem collected = service.create(updates.id(), "info", "release", null, null, "alice");
        service.end(collected.id(), "alice");
        for (int i = 0; i <= Announcements.ENDED_LIMIT; i++) {
            AnnouncementItem item = service.create(null, "info", "notice " + i, null, null, "alice");
            service.end(item.id(), "alice");
        }

        List<AnnouncementRow> rows = service.rows();
        assertThat(rows).hasSize(Announcements.ENDED_LIMIT + 1);
        assertThat(rows).extracting(r -> r.item().message()).contains("release").doesNotContain("notice 0");
    }

    @Test
    void updates_holdOnlyCollectedGroupsThatHaveStarted() {
        AnnouncementGroup updates = service.createGroup("Update", null, true, "alice");
        AnnouncementGroup maintenance = service.createGroup("Maintenance", null, false, "alice");
        AnnouncementItem released = service.create(updates.id(), "info", "v1", null, in(60), "alice");
        service.create(maintenance.id(), "info", "downtime", in(60), in(120), "alice");
        service.create(updates.id(), "info", "v2", in(120), in(180), "alice");

        List<UpdateNote> notes = service.updates();
        assertThat(notes).extracting(UpdateNote::message).containsExactly("v1");
        assertThat(notes.get(0).groupName()).isEqualTo("Update");
        assertThat(notes.get(0).id()).isEqualTo(released.id());
    }

    @Test
    void aRemovedGroupsAnnouncement_doesNotJoinAGroupMadeLater() {
        AnnouncementGroup removed = service.createGroup("Update", null, true, "alice");
        AnnouncementItem item = service.create(removed.id(), "info", "v1", null, null, "alice");
        service.deleteGroup(removed.id());

        service.createGroup("Release", null, true, "alice");

        assertThat(service.updates()).isEmpty();
        assertThat(service.rows()).singleElement().satisfies(row -> {
            assertThat(row.item().id()).isEqualTo(item.id());
            assertThat(row.groupName()).isNull();
        });
    }

    @Test
    void scheduledAnnouncement_goesUpOnceItsStartPasses_andItsStartIsThenFixed() {
        Instant t0 = Instant.parse("2030-01-01T00:00:00Z");
        service.clock = Clock.fixed(t0, ZoneOffset.UTC);
        AnnouncementGroup updates = service.createGroup("Update", null, true, "alice");
        String startsAt = t0.plus(Duration.ofMinutes(10)).toString();
        AnnouncementItem item = service.create(updates.id(), "info", "v3", startsAt, null, "alice");

        assertThat(service.current()).isNull();
        assertThat(service.updates()).isEmpty();

        service.clock = Clock.fixed(t0.plus(Duration.ofMinutes(10)), ZoneOffset.UTC);

        assertThat(service.current().message()).as("the cache holds the list, not the state").isEqualTo("v3");
        assertThat(service.updates()).extracting(UpdateNote::id).containsExactly(item.id());
        String later = t0.plus(Duration.ofHours(1)).toString();
        AnnouncementItem edited = service.update(item.id(), updates.id(), "info", "v3.1", later, null, "bob");
        assertThat(edited.startsAt()).isEqualTo(startsAt);
    }

    @Test
    void unreadableItems_areReadAsNone_butASaveDoesNotOverwriteThem() {
        String broken = "[{\"id\":1,\"message\":";
        store(Announcements.ITEMS, broken);

        assertThat(service.rows()).isEmpty();
        assertThat(service.current()).isNull();
        assertThatThrownBy(() -> service.create(null, "info", "new", null, null, "alice"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(stored(Announcements.ITEMS)).isEqualTo(broken);
    }

    @Test
    void unreadableGroups_areReadAsNone_butNeitherAGroupNorAnAnnouncementSaveOverwritesThem() {
        String broken = "[{\"id\":1,\"name\":";
        store(Announcements.GROUPS, broken);

        assertThat(service.groups()).isEmpty();
        assertThatThrownBy(() -> service.createGroup("Update", null, true, "alice"))
                .isInstanceOf(IllegalStateException.class);
        // 공지 저장도 그룹을 읽어 보관 상한을 고른다 — 모르는 채 고르면 업데이트 내역이 지워진다.
        assertThatThrownBy(() -> service.create(null, "info", "new", null, null, "alice"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(stored(Announcements.GROUPS)).isEqualTo(broken);
    }

    @Test
    void aDeploymentWithNoneDoesNotReReadWithinTheTtl_andAnotherInstancesSaveShowsOnceItPasses() {
        assertThat(service.current()).isNull();

        instance().create(null, "info", "maintenance tonight", null, null, "alice");
        advanceMillis(Announcements.CACHE_MILLIS - 1);
        assertThat(service.current()).as("none is cached too").isNull();

        advanceMillis(1);
        assertThat(service.current()).extracting(Announcement::message).isEqualTo("maintenance tonight");
    }

    @Test
    void theSavingInstanceSeesItsOwnSaveAtOnce() {
        Announcements other = instance();
        AnnouncementItem first = service.create(null, "info", "first", null, null, "alice");
        assertThat(service.current().message()).isEqualTo("first");
        assertThat(other.current().message()).isEqualTo("first");

        service.update(first.id(), null, "info", "changed", null, null, "alice");

        assertThat(service.current().message()).isEqualTo("changed");
        assertThat(other.current().message()).as("another instance waits for the TTL").isEqualTo("first");
    }
}
