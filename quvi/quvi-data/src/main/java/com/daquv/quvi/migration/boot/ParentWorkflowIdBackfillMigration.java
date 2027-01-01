package com.daquv.quvi.migration.boot;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 부모를 text_store {@code spawnedBy} 행에 두던 때의 하위 Workflow 를 {@code quvi_workflow.parent_workflow_id} 로 한 번 옮긴다 —
 * 옮기지 않으면 그 하위는 목록 최상위에 따로 선다. 이미 부모가 적힌 행은 덮지 않는다.
 *
 * <p>끝나면 quvi_startup_correction 에 표시를 남기고 다음 기동부터 건너뛴다. 기동 이관이라 끝날 때까지 quvi-data 가 요청을 받지 않는다
 * ({@code ReadinessGateFilter}). 옛 행은 지우지 않는다 — 하위 Workflow 가 정리될 때 함께 지워진다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 그 instance 가 새로 띄운 하위가 {@code spawnedBy} 에만 남아 있다가 이관이
 * 끝난 뒤 옮겨지지 못한다. 모든 instance 를 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ParentWorkflowIdBackfillMigration implements ApplicationRunner {

    static final String MARKER_ID = "parent-workflow-id-backfill";

    // 옛 배포가 끝 표시를 text_store(WORKFLOW)에 남긴 칸 — 있으면 끝난 것으로 읽는다. 배포에 저장된 키라 바꾸지 않는다.
    static final String LEGACY_DONE_FIELD = "done";

    // 부모를 컬럼으로 옮기기 전에 쓰던 text_store 필드 — 본문 첫 줄이 부모 workflowId 다.
    static final String LEGACY_SPAWNED_BY_FIELD = "spawnedBy";

    private final WorkflowRepository workflowRepository;
    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (startupCorrections.done(MARKER_ID)
                    || textStoreService.exists(TextStoreEntityType.WORKFLOW, MARKER_ID, LEGACY_DONE_FIELD)) {
                return;
            }
            long started = System.currentTimeMillis();
            int moved = backfill();
            startupCorrections.markDone(MARKER_ID);
            log.info("[ParentWorkflowId] 부모 컬럼 채움 - 하위 {}건, {}ms", moved, System.currentTimeMillis() - started);
        } catch (RuntimeException e) {
            // 화면 보조라 기동을 막지 않는다 — 표시가 남지 않았으니 다음 기동에 다시 돈다.
            log.warn("[ParentWorkflowId] 부모 컬럼 채우기 실패 - error: {}", e.toString());
        }
    }

    /** 옮긴 하위 수. */
    int backfill() {
        int moved = 0;
        for (var entry : textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, LEGACY_SPAWNED_BY_FIELD)
                .entrySet()) {
            String parentId = firstLine(entry.getValue());
            if (parentId != null && !parentId.equals(entry.getKey())) {
                moved += workflowRepository.setParentWorkflowIdIfAbsent(entry.getKey(), parentId);
            }
        }
        return moved;
    }

    private static String firstLine(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        String first = body.split("\n", -1)[0].trim();
        return first.isEmpty() ? null : first;
    }
}
