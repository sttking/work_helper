package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Universe 마다 Detection 읽기와 Prospector 가 훑은 자리가 text_store 칸에서 Universe 설정 행의 컬럼으로 옮겨질
 * 때, 배포에 저장돼 있던 자리가 기동 한 번으로 같은 시각 그대로 컬럼에 서고 끝 표시가 선다. 새 코드가 먼저 쓴 컬럼 값은 덮이지 않고,
 * 읽을 수 없던 Detection 읽기 자리는 비우지 않고(비우면 그 사이 turn 이 빠진다) 한정된 창의 앞으로 옮겨진다.
 *
 * Rule: DL-A2
 */
class ReadCursorColumnsMigrationTest extends BaseIntegrationTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);

    @Autowired private ReadCursorColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private EntityManager entityManager;

    private Long universeId;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ReadCursorColumnsMigration.MARKER_ID);
        universeId = universeRepository.save(Universe.builder().name("read-cursor-columns").build()).getUniverseId();
    }

    @Test
    void storedCursorsLandInTheirColumnsWithTheSameTime() {
        old(TextStoreEntityType.ANOMALY_WATCH, "auditCursor", "2026-11-25T08:15:30");
        old(TextStoreEntityType.PROSPECTOR, "cursor", "2026-11-24T21:00");

        migration.migrate(NOW);
        entityManager.flush();
        entityManager.clear();

        UniverseConfig config = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(config.getDetectionCursorAt()).isEqualTo(LocalDateTime.of(2026, 11, 25, 8, 15, 30));
        assertThat(config.getProspectorCursorAt()).isEqualTo(LocalDateTime.of(2026, 11, 24, 21, 0));
        assertThat(startupCorrections.existsById(ReadCursorColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aCursorTheNewCodeAlreadyWroteIsKept() {
        LocalDateTime written = NOW.minusMinutes(1);
        universeConfigRepository.editRow(universeId, row -> {
            row.setDetectionCursorAt(written);
            row.setProspectorCursorAt(written);
        });
        old(TextStoreEntityType.ANOMALY_WATCH, "auditCursor", "2026-11-01T00:00");
        old(TextStoreEntityType.PROSPECTOR, "cursor", "2026-11-01T00:00");

        migration.migrate(NOW);
        entityManager.flush();
        entityManager.clear();

        UniverseConfig config = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(config.getDetectionCursorAt()).isEqualTo(written);
        assertThat(config.getProspectorCursorAt()).isEqualTo(written);
    }

    @Test
    void anUnreadableDetectionCursorRestartsFromTheLookbackWindow_andAnUnreadableProspectorCursorStaysUnset() {
        old(TextStoreEntityType.ANOMALY_WATCH, "auditCursor", "yesterday-ish");
        old(TextStoreEntityType.PROSPECTOR, "cursor", "yesterday-ish");

        migration.migrate(NOW);
        entityManager.flush();
        entityManager.clear();

        UniverseConfig config = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(config.getDetectionCursorAt())
                .isEqualTo(NOW.minusHours(ReadCursorColumnsMigration.UNREADABLE_DETECTION_LOOKBACK_HOURS));
        assertThat(config.getProspectorCursorAt()).as("옛 코드도 없는 것으로 읽어 켠 시각부터 훑었다").isNull();
    }

    @Test
    void aCursorOfAUniverseThatIsGoneIsNotMoved() {
        Long gone = universeId + 100_000;
        textStoreService.write(TextStoreEntityType.ANOMALY_WATCH, String.valueOf(gone), "auditCursor", "2026-11-25T08:00");

        migration.migrate(NOW);
        entityManager.flush();
        entityManager.clear();

        assertThat(universeConfigRepository.findById(gone)).isEmpty();
    }

    private void old(TextStoreEntityType kind, String field, String value) {
        textStoreService.write(kind, String.valueOf(universeId), field, value);
    }
}
