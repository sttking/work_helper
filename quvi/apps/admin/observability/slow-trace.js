/**
 * Slow Log 한 줄의 trace 칸 → 그 발화의 Trace. DOM 없이 돈다. web_quvi observability/slow-trace.js 의 사본.
 *
 * trace 칸은 로그 패턴의 상관 ID 다 — quvi-data 는 `[sessionId/workflowId]`(session 없는 진입은 `/workflowId`, agent 밖의
 * 요청은 `/no-agent`), web_quvi 는 `[requestId]`(UUID, `/` 없음). 잇는 것은 workflowId 하나다 — Trace 가 그것을 주소로
 * 갖는다. requestId·no-agent 는 Trace 에 없는 것이라 글자로 남는다.
 */
const NO_AGENT = 'no-agent';

/** @return Trace 로 갈 workflowId, 없으면 null. */
export function traceWorkflowId(trace) {
    const t = trace == null ? '' : String(trace).trim();
    const slash = t.lastIndexOf('/');
    if (slash < 0) return null;
    const workflowId = t.slice(slash + 1).trim();
    return workflowId && workflowId !== NO_AGENT ? workflowId : null;
}
