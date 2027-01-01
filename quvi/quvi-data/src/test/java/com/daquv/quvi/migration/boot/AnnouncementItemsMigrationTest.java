package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.announcement.AnnouncementRowDto;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.announcement.AnnouncementService;

/**
 * Purpose: invariant — 목록이 되기 전의 배포 공지 한 칸이 공지 목록으로 옮겨질 때, 업그레이드 전에 올린 공지는 같은 문구·수준·올린
 * 사람으로 목록의 한 건이 되고 옛 칸은 지워진다. 목록이 이미 있으면 덮이지 않고 옛 칸만 지워지며, 읽을 수 없는 옛 칸은 남고 끝 표시가
 * 서며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class AnnouncementItemsMigrationTest extends BaseIntegrationTest {

    private static final String OLD = "{\"message\":\"old\",\"level\":\"warning\",\"expiresAt\":null,"
            + "\"updatedAt\":\"2026-01-01T00:00:00Z\",\"updatedBy\":\"alice\"}";

    @Autowired private AnnouncementItemsMigration migration;
    @Autowired private AnnouncementService announcementService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(AnnouncementItemsMigration.MARKER_ID);
    }

    @Test
    void anAnnouncementFromTheOldSlotBecomesOneItemOfTheList() {
        legacy(OLD);

        assertThat(migration.migrate()).isTrue();

        assertThat(announcementService.rows()).singleElement().satisfies(row -> {
            assertThat(row.item().message()).isEqualTo("old");
            assertThat(row.item().level()).isEqualTo("warning");
            assertThat(row.item().createdBy()).isEqualTo("alice");
            assertThat(row.item().startsAt()).isEqualTo("2026-01-01T00:00:00Z");
            assertThat(row.status()).isEqualTo("live");
        });
        assertThat(legacyCell()).isNull();
        assertThat(startupCorrections.existsById(AnnouncementItemsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aListNewCodeAlreadyWroteIsNotOverwrittenAndAFinishedRunReadsNothing() {
        announcementService.create(null, "info", "new", null, null, "bob");
        legacy(OLD);

        migration.run(null);
        assertThat(legacyCell()).isNull();
        legacy(OLD);
        migration.run(null);

        assertThat(announcementService.rows()).extracting(AnnouncementRowDto::item)
                .extracting("message").containsExactly("new");
        assertThat(legacyCell()).isEqualTo(OLD);
    }

    @Test
    void anUnreadableOldSlotIsLeftForHandRecovery() {
        legacy("not-json");

        assertThat(migration.migrate()).isFalse();

        assertThat(announcementService.rows()).isEmpty();
        assertThat(legacyCell()).isEqualTo("not-json");
        assertThat(startupCorrections.existsById(AnnouncementItemsMigration.MARKER_ID)).isTrue();
    }

    private void legacy(String json) {
        textStoreService.write(TextStoreEntityType.ANNOUNCEMENT, AnnouncementItemsMigration.ENTITY_ID,
                AnnouncementItemsMigration.LEGACY_FIELD, json);
    }

    private String legacyCell() {
        return textStoreService.read(TextStoreEntityType.ANNOUNCEMENT, AnnouncementItemsMigration.ENTITY_ID,
                AnnouncementItemsMigration.LEGACY_FIELD);
    }
}
