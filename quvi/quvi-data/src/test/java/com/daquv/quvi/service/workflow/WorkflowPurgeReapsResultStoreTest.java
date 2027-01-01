package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent·test turn 을 거두는 정리는 그 turn 의 NL2SQL 결과 저장소도 거둔다. 사용자 발화 turn 의
 *          결과는 건드리지 않는다.
 */
class WorkflowPurgeReapsResultStoreTest extends BaseIntegrationTest {

    @Autowired
    private WorkflowPurgeScheduler scheduler;
    @Autowired
    private WorkflowRepository workflowRepository;
    @Autowired
    private Nl2sqlResultStorageService storage;
    @Autowired
    private Nl2sqlResultRepository resultRepository;
    @Autowired
    private TextStoreRepository textStoreRepository;

    @Test
    void reapingAnExpiredTestTurnTakesItsResultStoreWithIt() {
        LocalDateTime longAgo = LocalDateTime.now().minusDays(60);
        String testTurn = turn("wf-cleanup-eval", WorkflowType.EVAL, longAgo);
        String userTurn = turn("wf-cleanup-user", WorkflowType.NL2SQL, longAgo);

        scheduler.cleanupExpiredWorkflowData();

        assertThat(resultFields(testTurn)).isEmpty();
        assertThat(resultRepository.findByWorkflowId(testTurn)).isEmpty();
        assertThat(resultFields(userTurn)).isNotEmpty();
        assertThat(resultRepository.findByWorkflowId(userTurn)).isPresent();
    }

    private String turn(String workflowId, String workflowType, LocalDateTime start) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId)
                .userId("u-cleanup")
                .workflowType(workflowType)
                .workflowStart(start)
                .workflowStatus(WorkflowStatus.completed)
                .build());
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(),
                new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)),
                        List.<Object[]>of(new Object[]{1})));
        item.setExecIndex(0);
        storage.saveItem(workflowId, "u-cleanup", item);
        return workflowId;
    }

    private List<String> resultFields(String workflowId) {
        return textStoreRepository.findFieldNamesWithPrefix(TextStoreEntityType.NL2SQL_RESULT.code(),
                workflowId, "exec:", PageRequest.of(0, 100));
    }
}
