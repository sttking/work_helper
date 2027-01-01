// Purpose: boundary — Slow Log 의 trace 칸은 로그 패턴의 상관 ID 이고(quvi-data `[sessionId/workflowId]`, web_quvi
// `[requestId]`), 그중 workflowId 만 Trace 의 주소가 된다. agent 밖의 요청(`no-agent`)과 web_quvi 의 requestId 는
// 링크가 되지 않는다. web_quvi 의 같은 시험 — 앱에서 그 주소는 앱 안의 발화 상세(`/admin/trace/workflows/{id}`)다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { traceWorkflowId } from '../admin/observability/slow-trace.js';
import { workflowHref } from '../admin/trace/trace-cells.js';

test('quvi 의 sessionId/workflowId 와 /workflowId 는 그 workflow 의 Trace 로 간다', () => {
    assert.equal(traceWorkflowId('s-123/wf-456'), 'wf-456');
    assert.equal(traceWorkflowId('/wf-456'), 'wf-456');
    assert.equal(workflowHref('wf 1/2'), '/admin/trace/workflows/wf%201%2F2');
});

test('agent 밖의 요청·web_quvi requestId·빈 칸은 링크가 아니다', () => {
    assert.equal(traceWorkflowId('/no-agent'), null);
    assert.equal(traceWorkflowId('s-1/no-agent'), null);
    assert.equal(traceWorkflowId('3f2a9c1e-7b1d-4c55-9a0e-2b6f1d0c9e11'), null);
    assert.equal(traceWorkflowId(''), null);
    assert.equal(traceWorkflowId(null), null);
    assert.equal(traceWorkflowId('s-1/'), null);
});
