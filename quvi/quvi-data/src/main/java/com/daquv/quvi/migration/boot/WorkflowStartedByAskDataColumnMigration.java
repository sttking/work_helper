package com.daquv.quvi.migration.boot;

import java.util.Map;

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
 * 데이터 표면의 AskData 로 시작한 turn 이라는 표시를 text_store(WORKFLOW) 칸에서 그 turn 행의 컬럼으로 한 번 옮긴다. 다 옮기면 끝
 * 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — turn 을 정리할 때 함께 지워진다.
 *
 * <p>옛 칸은 값이 {@code askdata} 일 때만 표시였다. 주인 행이 없는 칸은 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 표시가 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowStartedByAskDataColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "workflow-started-by-ask-data-column";

    // 옛 text_store 칸의 fieldName 과 표시 값 — 배포에 저장된 값이라 바꾸지 않는다.
    static final String ENTRY_FIELD = "entry";
    static final String ENTRY_ASK_DATA = "askdata";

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
            log.info("[WorkflowStartedByAskDataColumn] AskData 로 시작한 표시 {}개를 turn 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[WorkflowStartedByAskDataColumn] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> entry
                : textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, ENTRY_FIELD).entrySet()) {
            if (ENTRY_ASK_DATA.equals(entry.getValue())) {
                moved += workflowRepository.markStartedByAskData(entry.getKey());
            }
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }
}
