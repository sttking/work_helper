// Purpose: incident — the workflow detail when a read fails, as web_quvi's TraceDetailLoadFailureTest and TraceDetailLazyRefusalTest
// lock it. A refusal (outside the person's range, a deleted turn) shows quvi-data's reason, not a bare error (#2944, #2551); a
// missing turn says there is no record instead of quvi-data's "존재하지 않는 입력값입니다." (#8591); a failure after the turn
// was read still shows the head with the error, not an empty screen (#2551). The panes read their bodies lazily: a refused
// node state or generation shows its reason in that pane, and the rest of the detail stays. The result, report and VOCs are
// follow-up reads — when they fail only their place is empty.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { openDetail, wire, node, gen } from './trace-detail-page.mjs';

const refused = text => () => host.toolError(text);

test('거절은 quvi-data 의 사유를 보이고, 머리에는 목록으로만 선다', async () => {
    const { root } = await openDetail({ workflow: refused('이 발화를 볼 권한이 없습니다') });
    assert.equal(root.querySelector('.hd-empty').textContent, '이 발화를 볼 권한이 없습니다');
    assert.equal(root.querySelector('.hd-header__meta'), null);
    assert.equal(root.querySelector('.hd-header > a').getAttribute('href'), '/admin/trace?view=workflow');
    assert.equal(root.querySelector('.hd-content--tabs'), null);
});

test('없는 발화는 「존재하지 않는 입력값」 이 아니라 기록이 없다고 말한다', async () => {
    const { root } = await openDetail({ workflow: refused('존재하지 않는 입력값입니다.') });
    assert.equal(root.querySelector('.hd-empty').textContent, '이 Workflow 의 기록이 없습니다.');
});

test('발화를 읽은 뒤(폭포수)에서 실패하면 머리와 오류 한 줄이 선다 — 화면이 비지 않는다', async () => {
    const broken = wire({ inputQuestion: '지점별 잔액', nodes: [node('n-1', 'sqlAgent', 0, 500)], profile: '{}', sqlAttempts: '[{"sql":"SELECT 1"}]',
        reading: { discardedCallIds: [], attempts: [null], failedAt: null, subRunOwners: {}, answerItem: null } });
    const { root } = await openDetail({ workflow: broken });
    assert.equal(root.querySelector('.hd-title__text').textContent, '지점별 잔액');
    assert.equal(root.querySelector('.hd-title__id').textContent, 'wf-1');
    assert.equal(root.querySelector('.hd-empty').textContent, '상세를 불러오지 못했습니다.');
    assert.equal(root.querySelector('.hd-content--tabs'), null);
});

test('결과·보고서·신고를 못 읽어도 상세는 뜨고 그 자리만 빈다', async () => {
    const { root } = await openDetail({ workflow: wire({ nodes: [node('n-1', 'respondent', 0, 500)] }), vocs: refused('chat off') });
    traceTools.result(refused('boom'));
    const { TraceDetail } = await import('../admin/trace/trace-detail.js');
    await TraceDetail.open();
    await host.settle();
    assert.ok(root.querySelector('.hd-run'));
    assert.equal(root.querySelectorAll('.status-badge--voc').length, 0);
    assert.ok(root.querySelector('.hd-answer__body--none'));
});

test('판의 node 상태를 거절하면 그 판에 사유가 서고 — Generation 의 필드별 보기는 그 문장으로 — 나머지는 그대로다', async () => {
    const { root } = await openDetail({
        workflow: wire({ nodes: [node('n-1', 'sqlAgent', 0, 500, [gen('g-1', 0, 400, { hasOutput: false })], { hasState: true })] }),
        nodeState: refused('이 발화를 볼 권한이 없습니다'),
        generation: refused('발화를 찾을 수 없습니다')
    });
    const pane = root.querySelector('[data-pane="n0"]');
    assert.ok(!pane.hidden);
    // 첫 탭은 프롬프트(출력이 없다) — 필드별 보기가 받다가 거절됐다.
    const fields = pane.querySelector('[data-pf-load]');
    assert.equal(fields.textContent, '불러오지 못했습니다: 발화를 찾을 수 없습니다');
    await pane.querySelector('[data-dt-tab="state"]').click();
    await host.settle();
    const state = pane.querySelector('[data-dt-section="state"] .hd-json-viewer');
    assert.match(state.innerHTML, /role="alert"/);
    assert.match(state.textContent, /이 발화를 볼 권한이 없습니다/);
    assert.ok(root.querySelector('.hd-run'));
});

test('판의 본문은 그 칸의 도구로 받는다 — node 상태·Generation(필드별·전체)·turn 기록, 같은 열쇠는 한 번', async () => {
    const asked = [];
    const { root } = await openDetail({
        workflow: wire({ nodes: [node('n/1', 'sqlAgent', 0, 500, [gen('g-1', 0, 400)], { hasState: true })],
            records: [{ field: 'final_state:1', kind: 'FINAL_STATE', recordedAt: '2026-01-01T10:00:01' }] }),
        nodeState: args => { asked.push(['state', args]); return { state: '{"a":1}' }; },
        record: args => { asked.push(['record', args]); return { record: '{"b":2}' }; },
        generation: args => { asked.push(['generation', args]); return { format: 'structured', prompt: '========== SYSTEM ==========\nhi',
            fields: '{"messages":[{"role":"user","content":"q"}]}', output: '{"finishReason":"STOP","content":"done"}', failure: null }; }
    });
    // 첫 탭(출력)과 그 판의 필드별 보기가 같은 열쇠(byField)를 나눠 쓴다.
    assert.deepEqual(asked, [['generation', { workflowId: 'wf-1', view: 'llmCall', llmCalls: ['g-1'], byField: true }]]);
    const pane = root.querySelector('[data-pane="n0"]');
    assert.match(pane.querySelector('[data-dt-section="output"]').textContent, /done/);
    await pane.querySelector('[data-dt-tab="prompt"]').click();
    await host.settle();
    assert.equal(asked.length, 1);
    await pane.querySelector('[data-pf-view="full"]').click();
    await host.settle();
    assert.deepEqual(asked.at(-1), ['generation', { workflowId: 'wf-1', view: 'llmCall', llmCalls: ['g-1'] }]);
    assert.deepEqual(pane.querySelectorAll('[data-pf-jump] button').map(b => b.textContent), ['SYSTEM']);
    await pane.querySelector('[data-dt-tab="state"]').click();
    await host.settle();
    assert.deepEqual(asked.at(-1), ['state', { workflowId: 'wf-1', view: 'state', nodeId: 'n/1' }]);
    await root.querySelector('[data-row="r0"]').click();
    await host.settle();
    assert.deepEqual(asked.at(-1), ['record', { workflowId: 'wf-1', view: 'record', field: 'final_state:1' }]);
    assert.ok(root.querySelector('.hd-wf').classList.contains('hd-wf--records'), '기록 줄을 고르면 기록 보기가 켜진다');
});
