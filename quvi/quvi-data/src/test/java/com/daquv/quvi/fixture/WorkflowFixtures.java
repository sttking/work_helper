package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;

import java.time.LocalDateTime;

import static com.daquv.quvi.fixture.TestConstants.*;

/**
 * Workflow 테스트 픽스처
 */
public final class WorkflowFixtures {

    private WorkflowFixtures() {
    }

    public static Workflow createActiveWorkflow() {
        return createWorkflow(WORKFLOW_ID, WorkflowStatus.active);
    }

    public static Workflow createCompletedWorkflow() {
        return createWorkflow(WORKFLOW_ID, WorkflowStatus.completed);
    }

    public static Workflow createWorkflow(String workflowId, WorkflowStatus status) {
        return Workflow.builder()
                .workflowId(workflowId)
                .workflowStatus(status)
                .workflowStart(LocalDateTime.now())
                .build();
    }
}
