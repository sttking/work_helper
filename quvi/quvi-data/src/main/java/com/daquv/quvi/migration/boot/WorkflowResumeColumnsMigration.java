package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 중단된 workflow 를 이어 간 횟수와 시각을 text_store(WORKFLOW) 칸에서 그 turn 행의 컬럼으로 한 번 옮긴다. 다 옮기면 끝 표시를 남기고
 * 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — turn 을 정리할 때 함께 지워진다.
 *
 * <p>컬럼에 이미 값이 있는 행은 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 읽지 못하는 값은 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 값이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowResumeColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "workflow-resume-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String RESUME_COUNT_FIELD = "resumeCount";
    static final String RESUMED_AT_FIELD = "resumedAt";

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final WorkflowRepository workflowRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[WorkflowResumeColumns] 이어 간 횟수·시각 {}개 turn 을 turn 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[WorkflowResumeColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        Map<String, String> counts = textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, RESUME_COUNT_FIELD);
        Map<String, String> times = textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, RESUMED_AT_FIELD);
        Set<String> workflowIds = new LinkedHashSet<>(counts.keySet());
        workflowIds.addAll(times.keySet());
        int moved = 0;
        for (String workflowId : workflowIds) {
            Integer count = parseCount(counts.get(workflowId));
            LocalDateTime at = parseTime(times.get(workflowId));
            if (count == null && at == null) continue;
            moved += workflowRepository.setResumeIfAbsent(workflowId, count, at);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Integer parseCount(String raw) {
        try {
            return raw == null ? null : Integer.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // 옛 칸은 LocalDateTime#toString 으로 적었다.
    private static LocalDateTime parseTime(String raw) {
        try {
            return raw == null ? null : LocalDateTime.parse(raw.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
