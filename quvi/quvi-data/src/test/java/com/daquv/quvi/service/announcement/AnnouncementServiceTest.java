package com.daquv.quvi.service.announcement;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.announcement.AnnouncementGroupDto;
import com.daquv.quvi.dto.announcement.AnnouncementItemDto;
import com.daquv.quvi.dto.announcement.AnnouncementRowDto;
import com.daquv.quvi.dto.announcement.UpdateNoteDto;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 배포 공지는 떠 있는 구간이 서로 겹치지 않아 배너에 서는 것이 언제나 많아야 하나이고,
 *          업데이트 내역에 모이는 그룹의 공지는 보관 상한에 걸리지 않으며 이미 올라간 것만 chat 에 보인다.
 *          읽을 수 없는 칸은 화면에 빈 목록으로 읽히지만, 그 위에 쓰는 저장은 거절되고 칸은 그대로 남는다.
 *          예약 공지는 시작 시각이 지나는 순간 배너와 업데이트 내역에 오르고, 그때부터 시작 시각은 고칠 수 없다.
 */
public class AnnouncementServiceTest extends BaseIntegrationTest {

    @Autowired
    private AnnouncementService announcementService;
    @Autowired
    private TextStoreService textStoreService;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private NamedLock namedLock;

    private static String in(long seconds) {
        return Instant.now().plusSeconds(seconds).toString();
    }

    @Test
    public void overlappingAnnouncement_isRejectedAndNothingIsWritten() {
        announcementService.create(null, "info", "up until taken down", null, null, "alice");

        assertThatThrownBy(() -> announcementService.create(null, "info", "later", in(3600), in(7200), "bob"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Overlaps announcement #1");
        assertThat(announcementService.rows()).hasSize(1);
    }

    @Test
    public void scheduledAnnouncement_isNotUpUntilItsStart() {
        announcementService.create(null, "info", "now", null, in(3600), "alice");
        announcementService.create(null, "warning", "tonight", in(3600), in(7200), "alice");

        assertThat(announcementService.current().message()).isEqualTo("now");
        assertThat(announcementService.rows()).extracting(AnnouncementRowDto::status)
                .containsExactly("scheduled", "live");
    }

    @Test
    public void takingDown_endsItNowAndFreesTheTime() {
        AnnouncementItemDto item = announcementService.create(null, "info", "first", null, null, "alice");

        announcementService.end(item.id(), "bob");

        assertThat(announcementService.current()).isNull();
        assertThat(announcementService.rows().get(0).item().endedBy()).isEqualTo("bob");
        announcementService.create(null, "info", "second", null, null, "bob");
        assertThat(announcementService.current().message()).isEqualTo("second");
    }

    @Test
    public void endedAnnouncement_cannotBeEdited() {
        AnnouncementItemDto item = announcementService.create(null, "info", "first", null, null, "alice");
        announcementService.end(item.id(), "alice");

        assertThatThrownBy(() -> announcementService.update(item.id(), null, "info", "changed", null, null, "alice"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    public void endedAnnouncements_keepOnlyTheLimit_exceptThoseCollectedInUpdates() {
        AnnouncementGroupDto updates = announcementService.createGroup("Update", "v", true, "alice");
        AnnouncementItemDto collected = announcementService.create(updates.id(), "info", "release", null, null, "alice");
        announcementService.end(collected.id(), "alice");
        for (int i = 0; i <= AnnouncementService.ENDED_LIMIT; i++) {
            AnnouncementItemDto item = announcementService.create(null, "info", "notice " + i, null, null, "alice");
            announcementService.end(item.id(), "alice");
        }

        List<AnnouncementRowDto> rows = announcementService.rows();
        assertThat(rows).hasSize(AnnouncementService.ENDED_LIMIT + 1);
        assertThat(rows).extracting(r -> r.item().message()).contains("release").doesNotContain("notice 0");
    }

    @Test
    public void updates_holdOnlyCollectedGroupsThatHaveStarted() {
        AnnouncementGroupDto updates = announcementService.createGroup("Update", null, true, "alice");
        AnnouncementGroupDto maintenance = announcementService.createGroup("Maintenance", null, false, "alice");
        AnnouncementItemDto released = announcementService.create(updates.id(), "info", "v1", null, in(60), "alice");
        announcementService.create(maintenance.id(), "info", "downtime", in(60), in(120), "alice");
        announcementService.create(updates.id(), "info", "v2", in(120), in(180), "alice");

        List<UpdateNoteDto> notes = announcementService.updates();
        assertThat(notes).extracting(UpdateNoteDto::message).containsExactly("v1");
        assertThat(notes.get(0).groupName()).isEqualTo("Update");
        assertThat(notes.get(0).id()).isEqualTo(released.id());
    }

    @Test
    public void scheduledAnnouncement_goesUpOnceItsStartPasses_andItsStartIsThenFixed() {
        // 공유 bean 의 시계를 옮기면 같은 context 의 다른 테스트가 흔들린다 — 이 테스트만의 instance 에서 옮긴다.
        AnnouncementService service = new AnnouncementService(textStoreService, objectMapper, namedLock);
        Instant t0 = Instant.parse("2030-01-01T00:00:00Z");
        service.clock = Clock.fixed(t0, ZoneOffset.UTC);
        AnnouncementGroupDto updates = service.createGroup("Update", null, true, "alice");
        String startsAt = t0.plus(Duration.ofMinutes(10)).toString();
        AnnouncementItemDto item = service.create(updates.id(), "info", "v3", startsAt, null, "alice");

        assertThat(service.current()).isNull();
        assertThat(service.updates()).isEmpty();

        service.clock = Clock.fixed(t0.plus(Duration.ofMinutes(10)), ZoneOffset.UTC);

        assertThat(service.current().message()).isEqualTo("v3");
        assertThat(service.updates()).extracting(UpdateNoteDto::id).containsExactly(item.id());
        String later = t0.plus(Duration.ofHours(1)).toString();
        AnnouncementItemDto edited = service.update(item.id(), updates.id(), "info", "v3.1", later, null, "bob");
        assertThat(edited.startsAt()).isEqualTo(startsAt);
    }

    @Test
    public void unreadableItems_areReadAsNone_butASaveDoesNotOverwriteThem() {
        String broken = "[{\"id\":1,\"message\":";
        textStoreService.write(TextStoreEntityType.ANNOUNCEMENT, "GLOBAL", "items", broken);

        assertThat(announcementService.rows()).isEmpty();
        assertThatThrownBy(() -> announcementService.create(null, "info", "new", null, null, "alice"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(textStoreService.read(TextStoreEntityType.ANNOUNCEMENT, "GLOBAL", "items")).isEqualTo(broken);
    }

    @Test
    public void unreadableGroups_areReadAsNone_butNeitherAGroupNorAnAnnouncementSaveOverwritesThem() {
        String broken = "[{\"id\":1,\"name\":";
        textStoreService.write(TextStoreEntityType.ANNOUNCEMENT, "GLOBAL", "groups", broken);

        assertThat(announcementService.groups()).isEmpty();
        assertThatThrownBy(() -> announcementService.createGroup("Update", null, true, "alice"))
                .isInstanceOf(IllegalStateException.class);
        // 공지 저장도 그룹을 읽어 보관 상한을 고른다 — 모르는 채 고르면 업데이트 내역이 지워진다.
        assertThatThrownBy(() -> announcementService.create(null, "info", "new", null, null, "alice"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(textStoreService.read(TextStoreEntityType.ANNOUNCEMENT, "GLOBAL", "groups")).isEqualTo(broken);
    }
}
