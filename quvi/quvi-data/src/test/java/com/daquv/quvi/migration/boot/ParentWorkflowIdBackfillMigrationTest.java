package com.daquv.quvi.migration.boot;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 부모를 text_store {@code spawnedBy} 행에 두던 때의 하위 Workflow 가 부모 컬럼 도입 뒤 목록 최상위에 따로
 * 서던 일. 옛 행의 첫 줄(부모 workflowId)이 컬럼으로 옮겨지고, 이미 부모가 적힌 행은 덮이지 않으며, 다시 돌려도 결과가 같다.
 *
 * Rule: TR-I18
 */
class ParentWorkflowIdBackfillMigrationTest extends BaseIntegrationTest {

    @Autowired private ParentWorkflowIdBackfillMigration migration;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private WorkflowSpawnRecorder recorder;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrections startupCorrections;

    @Test
    void 옛_spawnedBy_행의_부모가_컬럼으로_옮겨지고_이미_적힌_부모는_덮이지_않는다() {
        save("bf-old-1", null);
        save("bf-old-2", null);
        save("bf-new", "bf-fresh-parent");
        legacy("bf-old-1", "bf-p\nnode-1\ncall-1");
        legacy("bf-old-2", "bf-p\n\n");
        legacy("bf-new", "bf-stale-parent\nnode-1\ncall-1");
        legacy("bf-gone", "bf-p\n\n");
        legacy("bf-self", "bf-self\n\n");
        legacy("bf-blank", " \n\n");

        int moved = migration.backfill();
        int again = migration.backfill();

        assertThat(moved).isEqualTo(2);
        assertThat(again).isZero();
        assertThat(recorder.parentOf("bf-old-1")).hasValue("bf-p");
        assertThat(recorder.parentOf("bf-old-2")).hasValue("bf-p");
        assertThat(recorder.parentOf("bf-new")).hasValue("bf-fresh-parent");
    }

    @Test
    void 끝_표시는_기동_보정_표에_서고_옛_text_store_표시도_끝난_것으로_읽는다() {
        startupCorrections.forget(ParentWorkflowIdBackfillMigration.MARKER_ID);
        save("bf-run-1", null);
        legacy("bf-run-1", "bf-p\n\n");

        migration.run(null);

        assertThat(startupCorrections.done(ParentWorkflowIdBackfillMigration.MARKER_ID)).isTrue();
        assertThat(textStoreService.exists(TextStoreEntityType.WORKFLOW, ParentWorkflowIdBackfillMigration.MARKER_ID,
                ParentWorkflowIdBackfillMigration.LEGACY_DONE_FIELD)).isFalse();
        assertThat(recorder.parentOf("bf-run-1")).hasValue("bf-p");

        startupCorrections.forget(ParentWorkflowIdBackfillMigration.MARKER_ID);
        save("bf-run-2", null);
        legacy("bf-run-2", "bf-p\n\n");
        textStoreService.write(TextStoreEntityType.WORKFLOW, ParentWorkflowIdBackfillMigration.MARKER_ID,
                ParentWorkflowIdBackfillMigration.LEGACY_DONE_FIELD, "1");

        migration.run(null);

        assertThat(recorder.parentOf("bf-run-2")).isEmpty();
    }

    private void legacy(String workflowId, String body) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId,
                ParentWorkflowIdBackfillMigration.LEGACY_SPAWNED_BY_FIELD, body);
    }

    private void save(String id, String parentId) {
        workflowRepository.save(Workflow.builder().workflowId(id).parentWorkflowId(parentId).userId("u")
                .workflowStart(LocalDateTime.now().minusMinutes(10)).workflowStatus(WorkflowStatus.completed)
                .workflowType("NL2SQL").build());
    }
}
