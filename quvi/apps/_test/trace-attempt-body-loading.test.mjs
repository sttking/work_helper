// web_quvi src/test/js/trace-attempt-body-loading.test.mjs 를 옮긴 것 — 앱의 trace/trace-viewers.js 가 본문을 GetWorkflowTrace 의 llmCall view 로 받는다.
// Purpose: incident — 2026-12-11, Trace 발화 상세에서 재시도가 있는 node 를 누르면 시도 칩 아래 본문이 받는 동안 아무 표시 없이
// 비어 있어 그 시도에 출력이 없는 것처럼 읽혔고, 프롬프트 탭으로 옮겨도 읽는 중인지 정말 빈 것인지 가를 수 없었다.
// 출력 판도 프롬프트 '필드별' 보기도 받는 동안은 그 자리에 Loading 표시를 세우고, 받은 뒤에는 본문으로 바꾼다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import './trace-detail-page.mjs';

const { renderViewers, lazyKey, clearLazy } = await import('../admin/trace/trace-viewers.js');

const settle = () => new Promise((resolve) => setTimeout(resolve, 0));

test('출력 판과 필드별 보기는 받는 동안 Loading 을 세우고 받은 뒤 본문으로 바꾼다', async () => {
    clearLazy();
    let release;
    const arrives = new Promise((resolve) => { release = resolve; });
    traceTools.llmCall(async (args) => {
        assert.deepEqual(args, { workflowId: 'w1', view: 'llmCall', llmCalls: ['g9'], byField: true });
        await arrives;
        return {
            output: JSON.stringify({ finishReason: 'STOP', content: 'THE ANSWER' }),
            fields: JSON.stringify({ messages: [{ role: 'user', content: 'THE QUESTION' }] }),
            format: 'structured', prompt: null, failure: null
        };
    });
    const key = lazyKey('generation', 'w1', 'g9', true);
    const doc = globalThis.document;
    doc.body.innerHTML = '<div data-dt-section="output"><div data-dt-call="1">'
        + `<div class="hd-json-viewer" data-pf-output data-lazy="${key}" data-lazy-field="output"></div></div></div>`
        + '<div data-dt-section="prompt"><div data-dt-call="1">'
        + `<div data-pf-pane="fields" data-pf-load data-lazy="${key}"></div></div></div>`;
    const output = doc.querySelector('[data-dt-section="output"] [data-dt-call]');
    const fields = doc.querySelector('[data-pf-load]');

    const done = Promise.all([
        renderViewers(doc.querySelector('[data-dt-section="output"]')),
        renderViewers(doc.querySelector('[data-dt-section="prompt"]')),
    ]);
    await settle();
    assert.ok(output.innerHTML.includes('role="status"'), '출력 판이 받는 동안 비어 있다: ' + output.innerHTML);
    assert.ok(fields.innerHTML.includes('role="status"'), '필드별 보기가 받는 동안 비어 있다: ' + fields.innerHTML);

    release();
    await done;
    assert.ok(output.textContent.includes('THE ANSWER'));
    assert.ok(fields.textContent.includes('THE QUESTION'));
    assert.ok(!fields.innerHTML.includes('role="status"'));
    assert.equal(host.calls.filter(c => c.name === 'GetWorkflowTrace').length, 1, '같은 열쇠는 한 번 받는다');
});
