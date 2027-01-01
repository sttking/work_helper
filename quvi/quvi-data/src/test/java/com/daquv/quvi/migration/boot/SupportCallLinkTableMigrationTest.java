package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.SupportCallLinkRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.SupportCallRecorder;
import com.daquv.quvi.service.workflow.SupportCallRecorder.Relation;

/**
 * Purpose: invariant — Support Call 의 대상이 text_store 의 두 칸에서 호출마다의 행으로 옮겨질 때, 업그레이드 전의 호출은 대상
 * turn 에서 그대로 찾히고 대상으로 되돌아간다. 새 코드가 이미 적은 호출은 옛 칸으로 덮이지 않고, 읽을 수 없던 칸은 옮겨지지
 * 않으며, 옛 칸은 두 쪽 다 지워지고 끝 표시가 선다.
 *
 * Rule: DL-A2
 */
class SupportCallLinkTableMigrationTest extends BaseIntegrationTest {

    private static final String SUBJECT = "turn-subject-1";

    @Autowired private SupportCallLinkTableMigration migration;
    @Autowired private SupportCallRecorder recorder;
    @Autowired private SupportCallLinkRepository linkRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(SupportCallLinkTableMigration.MARKER_ID);
    }

    @Test
    void aStoredCallIsFoundFromItsSubjectAfterTheMove() {
        String call = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0";
        legacy(call, SUBJECT, "ABOUT");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(recorder.callsOf(SUBJECT)).containsExactly(new SupportCallRecorder.CallRef(call, Relation.ABOUT));
        assertThat(recorder.subjectOf(call)).contains(new SupportCallRecorder.Subject(SUBJECT, Relation.ABOUT));
        assertThat(textStoreService.exists(TextStoreEntityType.WORKFLOW, call,
                SupportCallLinkTableMigration.LEGACY_SUBJECT_FIELD)).isFalse();
        assertThat(textStoreService.readByFieldPrefix(TextStoreEntityType.WORKFLOW, SUBJECT,
                SupportCallLinkTableMigration.LEGACY_INDEX_PREFIX)).isEmpty();
        assertThat(startupCorrections.existsById(SupportCallLinkTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aCallNewCodeAlreadyRecordedKeepsItsSubject() {
        String call = "1a2b3c4d-5e6f-7a8b-9c0d-1e2f3a4b5c6d";
        recorder.record(call, Relation.ABOUT, "turn-subject-new");
        legacy(call, SUBJECT, "ABOUT");

        assertThat(migration.migrate()).isZero();

        assertThat(recorder.subjectOf(call)).contains(new SupportCallRecorder.Subject("turn-subject-new", Relation.ABOUT));
        assertThat(recorder.callsOf(SUBJECT)).isEmpty();
        assertThat(textStoreService.exists(TextStoreEntityType.WORKFLOW, call,
                SupportCallLinkTableMigration.LEGACY_SUBJECT_FIELD)).isFalse();
    }

    @Test
    void anUnreadableSlotIsDroppedNotMoved() {
        String call = "2b3c4d5e-6f7a-8b9c-0d1e-2f3a4b5c6d7e";
        legacy(call, SUBJECT, "SPAWNED");

        assertThat(migration.migrate()).isZero();

        assertThat(linkRepository.findByCallWorkflowId(call)).isEmpty();
        assertThat(textStoreService.exists(TextStoreEntityType.WORKFLOW, call,
                SupportCallLinkTableMigration.LEGACY_SUBJECT_FIELD)).isFalse();
        assertThat(textStoreService.readByFieldPrefix(TextStoreEntityType.WORKFLOW, SUBJECT,
                SupportCallLinkTableMigration.LEGACY_INDEX_PREFIX)).isEmpty();
    }

    // 옛 기록기가 남긴 모양 — 대상 쪽 색인 칸을 먼저, 호출 쪽 정본을 다음에 썼다.
    private void legacy(String call, String subject, String relation) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, subject,
                SupportCallLinkTableMigration.legacyIndexKey(call), call + "\n" + relation);
        textStoreService.write(TextStoreEntityType.WORKFLOW, call,
                SupportCallLinkTableMigration.LEGACY_SUBJECT_FIELD, subject + "\n" + relation);
    }
}
