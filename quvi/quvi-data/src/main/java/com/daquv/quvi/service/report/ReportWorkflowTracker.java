package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.workflow.WorkflowLogLifecycle;
import com.daquv.quvi.service.workflow.WorkflowService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * 보고서 호출 1회를 quvi_workflow / quvi_node / quvi_log 추적 체계에 편입.
 *
 * <p>한 사이클(=한 HTTP 호출)이 한 workflow row + 한 node row를 만들고, 끝나면
 * workflow status를 complete로 닫는다. 좀비 workflow(active 상태로 무한 유지)와
 * 같은 workflow에 node N개 누적 문제를 구조적으로 차단한다.
 *
 * <p>사용:
 * <pre>
 *   return tracker.runAsync(workflowId, userId, "REPORT: title", "SaveReport",
 *       nodeId -&gt; service.doWork(nodeId));
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportWorkflowTracker {

    private final WorkflowService workflowService;
    private final NodeService nodeService;
    private final WorkflowLogLifecycle workflowLogLifecycle;

    private static final Map<String, Object> OK_STATE = Map.of("status", "ok");

    /**
     * 비동기 1회 호출 사이클: workflow init → node create → work → node finalize +
     * log flush → workflow complete.
     */
    public <T> CompletableFuture<T> runAsync(String workflowId, String userId, String inputQuestion,
                                              String operationName,
                                              Function<String, CompletableFuture<T>> work) {
        String nodeId = beginCycle(workflowId, userId, inputQuestion, operationName);

        CompletableFuture<T> future;
        try {
            future = work.apply(nodeId);
        } catch (RuntimeException e) {
            endCycleFailure(workflowId, nodeId, e);
            throw e;
        }
        if (future == null) {
            endCycleSuccess(workflowId, nodeId);
            return CompletableFuture.completedFuture(null);
        }
        return future.whenComplete((result, error) -> {
            if (error != null) {
                endCycleFailure(workflowId, nodeId, error);
            } else {
                endCycleSuccess(workflowId, nodeId);
            }
        });
    }

    /**
     * 동기 1회 호출 사이클.
     */
    public <T> T runSync(String workflowId, String userId, String inputQuestion,
                         String operationName, Function<String, T> work) {
        return runSync(workflowId, userId, inputQuestion, operationName, work, result -> OK_STATE);
    }

    /**
     * 동기 1회 호출 사이클 — 성공한 node 의 state 를 결과에서 만든다. trace 의 node state 가 그 호출의 in/out 이
     * 되는 자리(LLM 없이 도구만 도는 호출은 generation 이 없어 이것 말고 보일 곳이 없다).
     */
    public <T> T runSync(String workflowId, String userId, String inputQuestion, String operationName,
                         Function<String, T> work, Function<T, Map<String, Object>> stateOf) {
        String nodeId = beginCycle(workflowId, userId, inputQuestion, operationName);
        T result;
        try {
            result = work.apply(nodeId);
        } catch (RuntimeException e) {
            endCycleFailure(workflowId, nodeId, e);
            throw e;
        }
        endCycleSuccess(workflowId, nodeId, stateOfSafely(stateOf, result, nodeId));
        return result;
    }

    // 작업은 이미 성공했다 — state 를 못 만들었다고 결과를 버리거나 사이클을 열어 둘 수 없어 기본 state 로 닫는다.
    private <T> Map<String, Object> stateOfSafely(Function<T, Map<String, Object>> stateOf, T result, String nodeId) {
        try {
            return stateOf.apply(result);
        } catch (RuntimeException e) {
            log.warn("node state 생성 실패 - nodeId={}", nodeId, e);
            return OK_STATE;
        }
    }

    private String beginCycle(String workflowId, String userId, String inputQuestion, String operationName) {
        if (workflowId == null || workflowId.isBlank()) {
            throw new IllegalArgumentException("workflowId is required for tracking");
        }
        workflowService.initializeWorkflow(workflowId, userId, inputQuestion, WorkflowType.REPORT);
        workflowLogLifecycle.start(workflowId);
        String nodeId = UUID.randomUUID().toString();
        try {
            nodeService.createNode(workflowId, nodeId, operationName);
        } catch (RuntimeException e) {
            // workflow row 와 MDC 는 이미 열렸다 — 여기서 그냥 던지면 active row 가 남고 이 스레드의 다음 로그가 이 id 로 찍힌다.
            workflowLogLifecycle.finish(workflowId);
            markWorkflowErrorSilently(workflowId);
            throw e;
        }
        return nodeId;
    }

    private void endCycleSuccess(String workflowId, String nodeId) {
        endCycleSuccess(workflowId, nodeId, OK_STATE);
    }

    private void endCycleSuccess(String workflowId, String nodeId, Map<String, Object> state) {
        try {
            nodeService.completeNode(nodeId, state);
        } catch (Exception e) {
            log.warn("completeNode 실패 - nodeId={}", nodeId, e);
        }
        workflowLogLifecycle.finish(workflowId);
        completeWorkflowSilently(workflowId);
    }

    private void endCycleFailure(String workflowId, String nodeId, Throwable error) {
        try {
            nodeService.markNodeError(nodeId, error == null ? "unknown" : error.toString());
        } catch (Exception e) {
            log.warn("markNodeError 실패 - nodeId={}", nodeId, e);
        }
        workflowLogLifecycle.finish(workflowId);
        markWorkflowErrorSilently(workflowId);
    }

    private void completeWorkflowSilently(String workflowId) {
        try {
            workflowService.completeWorkflow(workflowId);
        } catch (Exception e) {
            log.warn("completeWorkflow 실패 - workflowId={}", workflowId, e);
        }
    }

    private void markWorkflowErrorSilently(String workflowId) {
        try {
            workflowService.markWorkflowError(workflowId);
        } catch (Exception e) {
            log.warn("markWorkflowError 실패 - workflowId={}", workflowId, e);
        }
    }
}
