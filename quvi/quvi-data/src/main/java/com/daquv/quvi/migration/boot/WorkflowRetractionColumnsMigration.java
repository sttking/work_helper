package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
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
 * 철회된 turn 의 표시(철회 시각·질문만 남긴 표시)를 text_store(WORKFLOW) 칸에서 그 turn 행의 컬럼으로 한 번 옮긴다. 다 옮기면 끝
 * 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — turn 을 정리할 때 함께 지워진다.
 *
 * <p>옛 칸은 <b>있는 것</b>이 철회였다 — 시각을 읽지 못해도 철회로 옮긴다. 컬럼에 이미 철회 시각이 있는 행은 덮지 않는다(새 코드가
 * 먼저 쓴 철회다). 주인 행이 없는 칸은 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 철회가 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowRetractionColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "workflow-retraction-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String RETRACTED_AT_FIELD = "retractedAt";
    static final String KEEPS_QUESTION_FIELD = "retractedKeepsQuestion";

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
            log.info("[WorkflowRetractionColumns] 철회 표시 {}개 turn 을 turn 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[WorkflowRetractionColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        Map<String, String> retracted = textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, RETRACTED_AT_FIELD);
        Set<String> keepsQuestion =
                textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, KEEPS_QUESTION_FIELD).keySet();
        LocalDateTime now = LocalDateTime.now();
        int moved = 0;
        for (Map.Entry<String, String> e : retracted.entrySet()) {
            String workflowId = e.getKey();
            LocalDateTime at = parseTime(e.getValue(), now);
            moved += keepsQuestion.contains(workflowId)
                    ? workflowRepository.markRetractedKeepingQuestion(workflowId, at)
                    : workflowRepository.markRetracted(List.of(workflowId), at);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    // 옛 칸은 LocalDateTime#toString 으로 적었다.
    private static LocalDateTime parseTime(String raw, LocalDateTime fallback) {
        try {
            return raw == null ? fallback : LocalDateTime.parse(raw.strip());
        } catch (DateTimeParseException e) {
            return fallback;
        }
    }
}
