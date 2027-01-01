package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SlBranchWriter;
import com.daquv.quvi.entity.SlBranchWriterId;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SlBranchWriterRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 옛 배포가 text_store 에 남긴 Semantic Layer branch 의 쓴 사람은 한 번의 기동 보정으로
 * {@code quvi_sl_branch_writer} 에 옮겨지고 옛 칸은 지워진다. 이미 table 에 선 사람은 덮이지 않고, 끝났다는 표시가 선 뒤에는
 * 옛 칸을 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class SlBranchWriterTableMigrationTest extends BaseIntegrationTest {

    private static final Long VERSION_ID = 9_000_027L;
    private static final Long OTHER_VERSION_ID = 9_000_028L;

    @Autowired private SlBranchWriterTableMigration migration;
    @Autowired private SlBranchWriterRepository writers;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void forgetEarlierRun() {
        // 기동 때 돈 이 보정이 남긴 표시를 지운다 — 테스트 transaction 이 끝나면 되돌아간다.
        startupCorrections.deleteById(SlBranchWriterTableMigration.MARKER_ID);
    }

    @Test
    void oldCellsMoveIntoTheTableAndAreDeleted() {
        legacyCell(VERSION_ID, "writer1", "{\"firstWriteAt\":\"2026-01-01T09:30:00\"}");
        legacyCell(VERSION_ID, "writer2", "not json");
        legacyCell(OTHER_VERSION_ID, "writer1", "{\"firstWriteAt\":\"2026-02-01T00:00:00\"}");
        LocalDateTime alreadyThere = LocalDateTime.of(2026, 3, 1, 0, 0);
        writers.saveAndFlush(SlBranchWriter.builder().versionId(OTHER_VERSION_ID).userId("writer1")
                .firstWriteAt(alreadyThere).build());

        migration.run(null);

        assertThat(writers.findUserIdsByVersionId(VERSION_ID)).containsExactlyInAnyOrder("writer1", "writer2");
        assertThat(writers.findUserIdsByVersionId(OTHER_VERSION_ID)).containsExactly("writer1");
        assertThat(writers.findById(new SlBranchWriterId(VERSION_ID, "writer1")).orElseThrow().getFirstWriteAt())
                .isEqualTo(LocalDateTime.of(2026, 1, 1, 9, 30));
        assertThat(writers.findById(new SlBranchWriterId(OTHER_VERSION_ID, "writer1")).orElseThrow()
                .getFirstWriteAt()).isEqualTo(alreadyThere);
        assertThat(textStoreService.readAllByField(TextStoreEntityType.SL_BRANCH_WRITER,
                SlBranchWriterTableMigration.LEGACY_FIELD)).isEmpty();
        assertThat(startupCorrections.existsById(SlBranchWriterTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void afterTheMarkerOldCellsAreNotReadAgain() {
        migration.run(null);
        legacyCell(VERSION_ID, "writer1", "{\"firstWriteAt\":\"2026-01-01T00:00:00\"}");

        migration.run(null);

        assertThat(writers.findUserIdsByVersionId(VERSION_ID)).isEmpty();
    }

    private void legacyCell(Long versionId, String userId, String body) {
        textStoreService.write(TextStoreEntityType.SL_BRANCH_WRITER, versionId + ":" + userId,
                SlBranchWriterTableMigration.LEGACY_FIELD, body);
    }
}
