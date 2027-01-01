// web_quvi src/test/js/trace-visible-attempt-not-queued.test.mjs 를 옮긴 것 — 앱의 trace/trace-viewers.js 가 본문을 GetWorkflowTrace 의 llmCall view 로 받는다.
// Purpose: incident — 2026-12-11, Trace 발화 상세에서 응답 오류로 다시 부른 node 의 출력 판을 열면 골라진 '시도 2' 가 한동안 빈 채로
// 서서 받은 글이 없는 것처럼 읽혔다. 판을 그리는 쪽이 숨은 '시도 1' 의 본문을 다 받은 뒤에야 보이는 시도를 받기 시작했다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import './trace-detail-page.mjs';

const { renderViewers, lazyKey, clearLazy } = await import('../admin/trace/trace-viewers.js');

const settle = async () => { for (let i = 0; i < 5; i++) await new Promise((resolve) => setTimeout(resolve, 0)); };

test('숨은 앞 시도의 본문이 오기 전에도 보이는 시도의 출력 판이 받은 글로 선다', async () => {
    clearLazy();
    let releaseHidden;
    const hiddenArrives = new Promise((resolve) => { releaseHidden = resolve; });
    traceTools.llmCall(async (args) => {
        if (args.llmCalls[0] === 'g1') {
            await hiddenArrives;
            return { output: JSON.stringify({ finishReason: 'ERROR', content: '' }), failure: 'timeout' };
        }
        if (args.llmCalls[0] === 'g2') return { output: JSON.stringify({ finishReason: 'STOP', content: 'SHOWN ANSWER' }) };
        throw new Error('unexpected ' + JSON.stringify(args));
    });
    const doc = globalThis.document;
    doc.body.innerHTML = '<div data-dt-section="output">'
        + `<div data-dt-call="0" hidden><div class="hd-json-viewer" data-pf-output data-lazy="${lazyKey('generation', 'w1', 'g1', true)}" data-lazy-field="output"></div></div>`
        + `<div data-dt-call="1"><div class="hd-json-viewer" data-pf-output data-lazy="${lazyKey('generation', 'w1', 'g2', true)}" data-lazy-field="output"></div></div>`
        + '</div>';
    const section = doc.querySelector('[data-dt-section]');
    const shown = section.querySelector('[data-dt-call="1"]');

    const done = renderViewers(section);
    await settle();
    assert.ok(shown.textContent.includes('SHOWN ANSWER'), '보이는 시도가 숨은 시도를 기다린다: ' + shown.innerHTML);

    releaseHidden();
    await done;
    assert.ok(section.querySelector('[data-dt-call="0"]').innerHTML.includes('timeout'));
});
