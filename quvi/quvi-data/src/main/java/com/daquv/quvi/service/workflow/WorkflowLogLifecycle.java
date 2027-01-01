package com.daquv.quvi.service.workflow;

import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.function.Supplier;

/**
 * Workflow 실행 구간 동안 MDC 에 trace 상관관계 ID ({@code sessionId} / {@code workflowId}) 를 세팅/정리한다.
 *
 * <p>⚠️ 여기는 <b>MDC scope 관리만</b> 한다 — 로그를 모으거나 DB 에 영속화하지 않는다(조회는 getLog 의
 * in-process ring + grep 소관). 세팅된 ID 는 {@code logback-spring.xml} 의 로그 패턴 {@code [%X{sessionId}/%X{workflowId}]} 로
 * 모든 로그 라인에 스탬핑되어, 동시 실행되는 여러 workflow 의 로그를 grep 으로 분리할 수 있게 한다
 * (trace 구조 session→workflow→node→generation 중 라인 수명과 일치하는 상위 2계층).
 * {@code ThreadContextTaskDecorator}/{@code AsyncExecutorConfig}/{@code Async} 가 MDC 맵을 async 경계 너머로 전파한다.
 *
 * <p>NL2SQL / agent / Report 등 모든 Workflow 실행 흐름이 공유.
 * {@code sessionId} 는 chat(session) 진입 에만 존재하므로 (의도된 비대칭 — direct caller /
 * agent / Report 는 {@code session_id = NULL}) 해당 진입만 2-arg overload 를 호출한다.
 */
@Slf4j
@Service
public class WorkflowLogLifecycle {

    private static final String SESSION_ID = "sessionId";
    private static final String WORKFLOW_ID = "workflowId";

    /** session 컨텍스트 없는 진입 (direct NL2SQL caller / Report). agent 는 {@link #within} 으로 세운다. */
    public void start(String workflowId) {
        putIfPresent(WORKFLOW_ID, workflowId);
    }

    /** chat(session) 진입 — sessionId + workflowId 를 함께 스탬핑. */
    public void start(String sessionId, String workflowId) {
        putIfPresent(SESSION_ID, sessionId);
        putIfPresent(WORKFLOW_ID, workflowId);
    }

    /**
     * {@code work} 가 도는 동안만 workflowId 를 세우고, 이 스레드의 MDC 는 들어올 때 값으로 되돌린다. 풀에 제출하는
     * 자리를 감싸면 {@code ThreadContextTaskDecorator} 가 제출 시점의 MDC 를 옮겨, 이어지는 단계들이 이 id 로 찍힌다.
     */
    public static <T> T within(String workflowId, Supplier<T> work) {
        String previous = MDC.get(WORKFLOW_ID);
        putIfPresent(WORKFLOW_ID, workflowId);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                MDC.remove(WORKFLOW_ID);
            } else {
                MDC.put(WORKFLOW_ID, previous);
            }
        }
    }

    /** 이 스레드의 MDC 가 {@code workflowId} 를 들고 있을 때만 지운다 — 다른 workflow 가 세운 id 는 남긴다. */
    public void finish(String workflowId) {
        removeIfHeld(WORKFLOW_ID, workflowId);
    }

    public void finish(String sessionId, String workflowId) {
        removeIfHeld(SESSION_ID, sessionId);
        removeIfHeld(WORKFLOW_ID, workflowId);
    }

    // 완료 콜백은 future 를 끝낸 스레드에서 돈다 — 그 스레드가 다른 workflow 의 id 를 세운 채라면 무조건 지우면 그쪽 로그가 id 를 잃는다.
    private static void removeIfHeld(String key, String value) {
        if (value != null && value.equals(MDC.get(key))) {
            MDC.remove(key);
        }
    }

    private static void putIfPresent(String key, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        MDC.put(key, value);
    }
}
