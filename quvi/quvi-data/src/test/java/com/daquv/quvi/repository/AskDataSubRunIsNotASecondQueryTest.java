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
 * Purpose: invariant — chat 질문 하나는 질의 하나다. 그 turn 이 AskData 로 띄운 하위 실행은 같은 NL2SQL 로 적혀도 Anomaly Watch 의
 * 점검·질의 수와 Detection·Suggestion 읽기 후보에 따로 들지 않는다. 부모가 quvi-data 에 없는 하위(바깥 호출자만 아는 turn)는 그 자체가 질의다.
 * Rule: AW-I4
 */
class AskDataSubRunIsNotASecondQueryTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_073L;
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 10, 1, 0, 0);
    private static final LocalDateTime UNTIL = LocalDateTime.of(2026, 11, 1, 0, 0);
    private static final LocalDateTime AT = LocalDateTime.of(2026, 10, 20, 10, 5);
    private static final List<WorkflowStatus> COMPLETED = List.of(WorkflowStatus.completed);

    @Autowired private WorkflowRepository workflows;

    private void save(String id, String parentId) {
        workflows.saveAndFlush(Workflow.builder().workflowId(id).parentWorkflowId(parentId).universeId(UNIVERSE)
                .userId("kim").workflowType(WorkflowType.NL2SQL).workflowStart(AT).workflowEnd(AT.plusMinutes(1))
                .workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void aChatTurnAndItsAskDataSubRunAreOneQuery() {
        save("ask-turn", null);
        save("ask-turn-sub", "ask-turn");
        save("ask-outside", "caller-own-turn-id");

        assertThat(workflows.findUserTurns(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, PageRequest.of(0, 100)))
                .extracting(Workflow::getWorkflowId).containsExactlyInAnyOrder("ask-turn", "ask-outside");
        assertThat(workflows.countUserTurnsByUser(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, "kim"))
                .extracting(r -> ((Number) r[1]).longValue()).containsExactly(2L);
        assertThat(workflows.countUserTurnsByHour(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, "kim"))
                .extracting(r -> ((Number) r[4]).longValue()).containsExactly(2L);
        assertThat(workflows.findTopLevelTurnsEndedAfter(UNIVERSE, WorkflowType.USER_QUESTION, COMPLETED, FROM))
                .extracting(Workflow::getWorkflowId).containsExactlyInAnyOrder("ask-turn", "ask-outside");
    }
}
