package com.daquv.quvi.service.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/**
 * Purpose: refactor-safety — workflow 의 log 문맥을 닫는 일은 그 workflow(와 session)가 세운 id 만 지운다. 같은 스레드의
 * MDC 에 다른 workflow 의 id 가 서 있으면 남겨, 그쪽 로그 라인이 id 를 잃지 않는다.
 */
class WorkflowLogFinishClearsOnlyItsOwnIdTest {

    private final WorkflowLogLifecycle lifecycle = new WorkflowLogLifecycle();

    @AfterEach
    void clearThread() {
        MDC.clear();
    }

    @Test
    void finishClearsTheIdsItsOwnStartSet() {
        lifecycle.start("s-1", "w-1");

        lifecycle.finish("s-1", "w-1");

        assertThat(MDC.get("sessionId")).isNull();
        assertThat(MDC.get("workflowId")).isNull();
    }

    @Test
    void finishLeavesAnotherWorkflowsIdInPlace() {
        lifecycle.start("w-other");

        lifecycle.finish("w-1");

        assertThat(MDC.get("workflowId")).isEqualTo("w-other");
    }

    @Test
    void sessionFinishLeavesAnotherSessionsIdsInPlace() {
        lifecycle.start("s-other", "w-other");

        lifecycle.finish("s-1", "w-1");

        assertThat(MDC.get("sessionId")).isEqualTo("s-other");
        assertThat(MDC.get("workflowId")).isEqualTo("w-other");
    }
}
