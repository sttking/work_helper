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
 * Purpose: invariant — 발화 뽑기 수확이 읽은 지점과 마지막으로 시작한 시각이 text_store 칸에서 Universe 설정 행의 컬럼으로 옮겨질
 * 때, 배포에 저장돼 있던 시각이 기동 한 번으로 그대로 컬럼에 서고 끝 표시가 선다. 새 코드가 먼저 쓴 컬럼 값은 덮이지 않고, 읽을
 * 수 없던 값과 없어진 Universe 의 값은 옮기지 않는다.
 *
 * Rule: DL-A2
 */
class UtteranceHarvestTimesMigrationTest extends BaseIntegrationTest {

    @Autowired private UtteranceHarvestTimesMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private EntityManager entityManager;

    private Long universeId;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(UtteranceHarvestTimesMigration.MARKER_ID);
        universeId = universeRepository.save(Universe.builder().name("utterance-harvest-times").build()).getUniverseId();
    }

    @Test
    void storedTimesLandInTheirColumnsWithTheSameTime() {
        old(universeId, "utteranceWatermark", "2026-11-25T08:15:30");
        old(universeId, "utteranceAttempt", "2026-11-24T21:00");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        UniverseConfig config = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(config.getUtteranceHarvestWatermarkAt()).isEqualTo(LocalDateTime.of(2026, 11, 25, 8, 15, 30));
        assertThat(config.getUtteranceHarvestAttemptAt()).isEqualTo(LocalDateTime.of(2026, 11, 24, 21, 0));
        assertThat(startupCorrections.existsById(UtteranceHarvestTimesMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aTimeTheNewCodeAlreadyWroteIsKept() {
        LocalDateTime written = LocalDateTime.of(2026, 11, 26, 11, 59);
        universeConfigRepository.editRow(universeId, row -> {
            row.setUtteranceHarvestWatermarkAt(written);
            row.setUtteranceHarvestAttemptAt(written);
        });
        old(universeId, "utteranceWatermark", "2026-11-01T00:00");
        old(universeId, "utteranceAttempt", "2026-11-01T00:00");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        UniverseConfig config = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(config.getUtteranceHarvestWatermarkAt()).isEqualTo(written);
        assertThat(config.getUtteranceHarvestAttemptAt()).isEqualTo(written);
    }

    @Test
    void anUnreadableTimeStaysUnset() {
        old(universeId, "utteranceWatermark", "yesterday-ish");
        old(universeId, "utteranceAttempt", "yesterday-ish");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        assertThat(universeConfigRepository.findById(universeId)).isEmpty();
    }

    @Test
    void aTimeOfAUniverseThatIsGoneIsNotMoved() {
        Long gone = universeId + 100_000;
        old(gone, "utteranceWatermark", "2026-11-25T08:00");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        assertThat(universeConfigRepository.findById(gone)).isEmpty();
    }

    private void old(Long universe, String field, String value) {
        textStoreService.write(TextStoreEntityType.STARTER_QUESTION_DRAW, String.valueOf(universe), field, value);
    }
}
