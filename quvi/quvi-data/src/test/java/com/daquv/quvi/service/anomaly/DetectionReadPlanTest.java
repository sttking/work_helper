package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.Workflow;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Detection 읽기는 제외 대상과 이미 읽은 turn 을 읽지 않고, 끝난 순서로 읽으며, 다음 훑기는 아직 읽지
 * 못한 가장 이른 turn 앞에서 시작하고 뒤로 가지 않는다.
 *

 */
class DetectionReadPlanTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 3, 10, 0);

    private static Workflow turn(String id, String user, int minute) {
        return Workflow.builder().workflowId(id).userId(user).workflowEnd(T0.plusMinutes(minute)).build();
    }

    @Test
    void due_skipsExcludedAndAlreadyRead_inEndOrder() {
        AnomalyRules rules = new AnomalyRules();
        AnomalyRules.Exclusion svc = new AnomalyRules.Exclusion();
        svc.setUserId("svc");
        rules.getExclusions().add(svc);

        List<Workflow> due = DetectionReadPlan.due(
                List.of(turn("c", "kim", 3), turn("a", "kim", 1), turn("s", "svc", 2), turn("d", "lee", 4)),
                Set.of("d"), rules);

        assertThat(due).extracting(Workflow::getWorkflowId).containsExactly("a", "c");
    }

    @Test
    void nextCursor_stopsJustBeforeTheEarliestUndoneTurn_andNeverMovesBack() {
        LocalDateTime now = T0.plusHours(1);

        assertThat(DetectionReadPlan.nextCursor(T0, now, List.of(T0.plusMinutes(30), T0.plusMinutes(20))))
                .isEqualTo(T0.plusMinutes(20).minusSeconds(1));
        assertThat(DetectionReadPlan.nextCursor(T0, now, List.of())).isEqualTo(now);
        assertThat(DetectionReadPlan.nextCursor(T0, now, List.of(T0.minusMinutes(5)))).isEqualTo(T0);
    }
}
