package com.daquv.quvi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;

/**
 * Purpose: property — Detection 읽기 현황이 훑는 turn 수는 조회가 묶는다. 쪽 크기만큼만 읽고, 가장 늦게 끝난 turn 부터 남기며, 제외 대상과
 * 사용자가 없는 turn 은 쪽을 차지하지 않는다 — 하루치를 다 읽은 뒤 자르면 상한이 메모리를 묶지 못하고 남는 turn 도 임의다.
 * 제외 대상은 대문자로 접은 id 로 건다 — 조회가 DBMS 의 collation 과 무관하게 대소문자만 다른 계정을 함께 뺀다.
 */
class DetectionCoverageScanIsBoundedInTheQueryTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_074L;
    private static final LocalDateTime SINCE = LocalDateTime.of(2026, 11, 2, 12, 0);
    private static final List<WorkflowStatus> STATUSES = List.of(WorkflowStatus.completed, WorkflowStatus.error);

    @Autowired private WorkflowRepository workflows;

    private void save(String id, String user, int minutesAfter) {
        LocalDateTime end = SINCE.plusMinutes(minutesAfter);
        workflows.saveAndFlush(Workflow.builder().workflowId(id).universeId(UNIVERSE).userId(user)
                .workflowType(WorkflowType.NL2SQL).workflowStart(end.minusMinutes(1)).workflowEnd(end)
                .workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void readsOnlyOnePageOfTheLatestTurns_andExcludedOrUserlessTurnsTakeNoPlaceInIt() {
        save("cov-old", "kim", 10);
        save("cov-mid", "lee", 20);
        save("cov-new", "kim", 30);
        save("cov-bot", "svc", 40);
        save("cov-nouser", null, 50);
        save("cov-before", "kim", -10);

        assertThat(workflows.findRecentTopLevelUserTurnsEndedAfter(UNIVERSE, WorkflowType.USER_QUESTION, STATUSES,
                SINCE, PageRequest.of(0, 2))).extracting(Workflow::getWorkflowId).containsExactly("cov-bot", "cov-new");
        assertThat(workflows.findRecentTopLevelUserTurnsEndedAfterExcluding(UNIVERSE, WorkflowType.USER_QUESTION,
                STATUSES, SINCE, List.of("SVC"), PageRequest.of(0, 2)))
                .extracting(Workflow::getWorkflowId).containsExactly("cov-new", "cov-mid");
    }
}
