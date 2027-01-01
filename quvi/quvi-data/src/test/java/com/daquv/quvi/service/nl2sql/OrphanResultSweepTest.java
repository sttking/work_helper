package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Nl2sqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-14, workflow 를 잃은 결과 저장소가 거둬지지 않고 쌓여 결과 16.4만 건 중 14.2만 건을
 *          차지했다(정리가 결과를 함께 거두기 전에 거둔 turn 의 것).
 */
class OrphanResultSweepTest extends BaseIntegrationTest {

    @Autowired
    private OrphanResultSweepScheduler sweeper;
    @Autowired
    private WorkflowRepository workflowRepository;
    @Autowired
    private Nl2sqlResultStorageService storage;
    @Autowired
    private Nl2sqlResultRepository resultRepository;
    @Autowired
    private TextStoreRepository textStoreRepository;

    @Test
    void reapsOldResultsWhoseWorkflowIsGoneAndKeepsTheRest() {
        LocalDateTime longAgo = LocalDateTime.now().minusDays(60);
        String orphan = result("wf-orphan-old", longAgo);
        String fresh = result("wf-orphan-fresh", LocalDateTime.now());
        workflowRepository.save(Workflow.builder()
                .workflowId("wf-orphan-owned")
                .userId("u-orphan")
                .workflowType(WorkflowType.NL2SQL)
                .workflowStart(longAgo)
                .workflowStatus(WorkflowStatus.completed)
                .build());
        String owned = result("wf-orphan-owned", longAgo);

        sweeper.sweep();

        assertThat(resultFields(orphan)).isEmpty();
        assertThat(resultRepository.findByWorkflowId(orphan)).isEmpty();
        assertThat(resultFields(fresh)).isNotEmpty();
        assertThat(resultRepository.findByWorkflowId(fresh)).isPresent();
        assertThat(resultFields(owned)).isNotEmpty();
        assertThat(resultRepository.findByWorkflowId(owned)).isPresent();
    }

    private String result(String workflowId, LocalDateTime createdAt) {
        resultRepository.save(Nl2sqlResult.builder()
                .workflowId(workflowId)
                .userId("u-orphan")
                .createdAt(createdAt)
                .build());
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(),
                new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)),
                        List.<Object[]>of(new Object[]{1})));
        item.setExecIndex(0);
        storage.saveItem(workflowId, "u-orphan", item);
        return workflowId;
    }

    private List<String> resultFields(String workflowId) {
        return textStoreRepository.findFieldNamesWithPrefix(TextStoreEntityType.NL2SQL_RESULT.code(),
                workflowId, "exec:", PageRequest.of(0, 100));
    }
}
