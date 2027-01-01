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
 * 답으로 고치는 run 의 Issue·Branch 와 Branch 에 쓴 표시를 text_store(WORKFLOW) 칸에서 그 turn 행의 컬럼으로 한 번 옮긴다. 다 옮기면
 * 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — turn 을 정리할 때 함께 지워진다.
 *
 * <p>Issue 가 컬럼에 이미 있는 행은 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. Branch 는 Issue 와 함께만 옮긴다(제출이 둘을
 * 함께 적었다). Branch 에 쓴 표시는 옛 칸이 <b>있는 것</b>이 표시였다 — 내용은 보지 않는다. 주인 행이 없거나 읽지 못하는 값은
 * 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 값이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowAnswerColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "workflow-answer-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String ISSUE_FIELD = "answerIssueId";
    static final String BRANCH_FIELD = "answerBranchVersionId";
    static final String WROTE_FIELD = "answerWroteToBranch";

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
            log.info("[WorkflowAnswerColumns] 답 run 의 좌표·Branch 에 쓴 표시 {}개를 turn 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[WorkflowAnswerColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        int moved = 0;
        Map<String, String> branches = textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, BRANCH_FIELD);
        for (Map.Entry<String, String> issue
                : textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, ISSUE_FIELD).entrySet()) {
            Long issueId = parseId(issue.getValue());
            if (issueId == null) continue;
            moved += workflowRepository.recordAnswer(issue.getKey(), issueId, parseId(branches.get(issue.getKey())));
        }
        for (String workflowId : textStoreService.readAllByField(TextStoreEntityType.WORKFLOW, WROTE_FIELD).keySet()) {
            moved += workflowRepository.markAnswerWroteToBranch(workflowId);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseId(String raw) {
        try {
            return raw == null ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
