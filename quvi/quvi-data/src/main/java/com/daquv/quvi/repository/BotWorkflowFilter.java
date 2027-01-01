package com.daquv.quvi.repository;

import com.daquv.quvi.entity.WorkflowType;

/**
 * Bot/test cleanup·scope 필터 — {@code quvi_workflow.workflow_type} 컬럼 기준.
 *
 * ⛔ workflowId prefix LIKE 로 되돌리지 말 것 — {@code bot-eval-} 류 접두어 12종을 나열해야 하고
 * 새 접두어가 생기면 조용히 빠진다. 판정은 {@link WorkflowType} 컬럼으로만 한다.
 *
 * <p>⚠️ {@code workflow_type} 이 NULL 인 오래된 행은 이 필터에 <b>안 잡힌다</b>(backfill 하지 않았다).
 */
public final class BotWorkflowFilter {
    private BotWorkflowFilter() {}

    // alias 'w' — WorkflowRepository용
    // @Query 안에서 쓰이므로 compile-time 상수로 남아야 한다 — List.of(...) 를 join 하는 식으로 바꾸면 컴파일이 깨진다.
    public static final String W =
        "AND w.workflowType IN ('" + WorkflowType.QUVI_BOT + "', '" + WorkflowType.BOT_TRIGGER + "', '"
            + WorkflowType.BOT_TEST + "', '" + WorkflowType.EVAL + "')";
}
