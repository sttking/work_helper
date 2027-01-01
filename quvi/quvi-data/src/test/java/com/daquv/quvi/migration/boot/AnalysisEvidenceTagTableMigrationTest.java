package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceRecorder;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;

/**
 * Purpose: invariant — 분석 근거 tag 가 text_store 의 tag 줄에서 turn·tag 마다의 행으로 옮겨질 때, 업그레이드 전의 기록은 tag 줄이
 * 여러 조각에 걸쳤어도 모든 tag 로 그대로 걸린다. 새 코드가 이미 다시 적은 turn 의 tag 는 옛 줄로 덮이지 않고, 옛 칸은 지워지며,
 * 끝 표시가 선다.
 *
 * Rule: DL-A2
 */
class AnalysisEvidenceTagTableMigrationTest extends BaseIntegrationTest {

    @Autowired private AnalysisEvidenceTagTableMigration migration;
    @Autowired private AnalysisEvidenceStore store;
    @Autowired private AnalysisEvidenceQueryRepository queryRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(AnalysisEvidenceTagTableMigration.MARKER_ID);
    }

    @Test
    void aStoredTagLineIsFoundByEveryTagAfterTheMove() {
        turn("ev-legacy-wide");
        Set<String> tags = new LinkedHashSet<>(List.of("U:3", "C:CHAT"));
        for (int i = 0; i < 250; i++) {
            String tag = AnalysisEvidenceRecorder.modelTag("wide_" + i);
            tags.add(tag);
            tags.add(tag + ":" + AnalysisEvidenceRecorder.FLAG_USED);
        }
        // 옛 기록기가 남긴 모양 — 줄바꿈으로 가르고, 조각을 채우던 빈 줄이 섞여 있다
        legacy("ev-legacy-wide", "\n" + String.join("\n", tags) + "\n\n\n\n");

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(store.tags("ev-legacy-wide")).containsExactlyInAnyOrderElementsOf(tags);
        for (String tag : tags) {
            assertThat(queryRepository.count(condition(List.of(tag)))).as(tag).isEqualTo(1L);
        }
        assertThat(textStoreService.exists(TextStoreEntityType.WORKFLOW, "ev-legacy-wide",
                AnalysisEvidenceTagTableMigration.LEGACY_KEYS_FIELD)).isFalse();
        assertThat(startupCorrections.existsById(AnalysisEvidenceTagTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aTurnNewCodeAlreadyRecordedKeepsItsTags() {
        turn("ev-legacy-rerecorded");
        legacy("ev-legacy-rerecorded", "\nU:3\nC:NL2SQL\n");
        store.write("ev-legacy-rerecorded", "{}", Set.of("U:4", "C:CHAT"));

        assertThat(migration.migrate()).isZero();

        assertThat(store.tags("ev-legacy-rerecorded")).containsExactlyInAnyOrder("U:4", "C:CHAT");
        assertThat(textStoreService.exists(TextStoreEntityType.WORKFLOW, "ev-legacy-rerecorded",
                AnalysisEvidenceTagTableMigration.LEGACY_KEYS_FIELD)).isFalse();
    }

    private void turn(String workflowId) {
        workflowRepository.save(Workflow.builder().workflowId(workflowId).userId("analyst21")
                .workflowStart(LocalDateTime.now().minusMinutes(5)).workflowStatus(WorkflowStatus.completed).build());
    }

    private void legacy(String workflowId, String joined) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId,
                AnalysisEvidenceTagTableMigration.LEGACY_KEYS_FIELD, joined);
    }

    private static AnalysisEvidenceQueryRepository.Condition condition(List<String> tags) {
        return new AnalysisEvidenceQueryRepository.Condition(new ArrayList<>(tags), null, "analyst21", true, null,
                TraceScope.ALL, null, null);
    }
}
