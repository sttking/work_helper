package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Saved SQL 행의 작은 값 셋(좌표 바로잡기 표시, 만든 보고서, 파라미터 출처)이 text_store 칸에서 그 행의 컬럼으로
 * 옮겨질 때, 배포에 남아 있던 값은 기동 한 번으로 그 행에 같은 값으로 서고(값이 없던 행은 비어 있는 그대로), 새 코드가 먼저 적은 값은
 * 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class SavedSqlOwnedColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private SavedSqlOwnedColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private SavedSqlBindingService savedSqlBindingService;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(SavedSqlOwnedColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandOnTheirOwnRow() {
        Long marked = newRow();
        Long plain = newRow();
        old(marked, "1", "77", "PERSON");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(savedSqlBindingService.isCoordinateChecked(marked)).isTrue();
        assertThat(savedSqlRepository.madeByReportIdOf(marked)).isEqualTo(77L);
        assertThat(savedSqlRepository.findById(marked).orElseThrow().getParameterOrigin()).isEqualTo("PERSON");
        assertThat(savedSqlBindingService.isCoordinateChecked(plain)).isFalse();
        assertThat(savedSqlRepository.madeByReportIdOf(plain)).isNull();
        assertThat(savedSqlRepository.findById(plain).orElseThrow().getParameterOrigin()).isNull();
        assertThat(startupCorrections.existsById(SavedSqlOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Long written = newRow();
        Long late = newRow();
        savedSqlBindingService.recordMadeByReport(written, 5L);
        old(written, null, "77", "NOT_AN_ORIGIN");

        migration.run(null);
        old(late, "1", "88", "PERSON");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(savedSqlRepository.madeByReportIdOf(written)).isEqualTo(5L);
        assertThat(savedSqlRepository.findById(written).orElseThrow().getParameterOrigin())
                .as("모르는 값은 칸이 없는 것과 같다").isNull();
        assertThat(savedSqlBindingService.isCoordinateChecked(late)).isFalse();
        assertThat(savedSqlRepository.madeByReportIdOf(late)).isNull();
    }

    private Long newRow() {
        return savedSqlRepository.saveAndFlush(SavedSql.builder().userId("user1").universeId(1L)
                .source(SavedSqlSource.REPORT).build()).getBookmarkId();
    }

    private void old(Long bookmarkId, String checked, String madeBy, String origin) {
        String id = String.valueOf(bookmarkId);
        if (checked != null) {
            textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id,
                    SavedSqlOwnedColumnsMigration.COORDINATE_CHECKED_FIELD, checked);
        }
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id, SavedSqlOwnedColumnsMigration.MADE_BY_REPORT_FIELD,
                madeBy);
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id,
                SavedSqlOwnedColumnsMigration.PARAMETER_ORIGIN_FIELD, origin);
    }
}
