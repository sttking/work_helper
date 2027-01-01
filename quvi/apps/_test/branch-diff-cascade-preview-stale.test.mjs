// Purpose: incident — 2026-11-04 코드 리뷰(#2826): 병합 창에서 항목 선택을 연달아 바꾸면 앞 선택의 늦은 Eval Case 영향
// 미리보기가 지금 선택의 칸을 덮었고, 미리보기가 실패하면 앞 선택의 목록이 merge 버튼 옆에 그대로 남았다.
// web_quvi src/test/js/branch-diff-cascade-preview-stale.test.mjs 에서 옮김 — 흉내만 REST(checkConflicts·getReviewStatus·
// previewEvalCaseCascade) → 호스트의 tools/call(ReadVersions view conflicts·reviewStatus, EditVersions op test evalCaseCascade).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '', t: (key, ...args) => [key, ...args].join(' ') });
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { BranchDiffModal } = await import('../admin/version/diff-modal.js');

const affected = no => ({ affected: [{ evalCaseId: 900 + no, displayNo: no, inputQuestion: 'q' + no, reason: 'r' }] });
host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body: args.view === 'reviewStatus' ? { canMerge: true } : {
    hasConflicts: false,
    branchDiff: {
        summary: { deleted: 2 },
        entries: [
            { category: 'column', name: 'orders.a', status: 'DELETED' },
            { category: 'column', name: 'orders.b', status: 'DELETED' }
        ]
    },
    evalCaseCascadePreview: affected(1)
} } });

/** 테스트가 푸는 미리보기 요청들 — 보낸 선택과 함께 쌓인다. */
const pending = [];
const tested = result => ({ success: true, data: { message: 'Nothing was changed.', test: 'evalCaseCascade', result } });
host.tools.EditVersions = (args) => new Promise((resolve, reject) => pending.push({ args, resolve, reject }));

const tick = async () => { for (let i = 0; i < 5; i++) await new Promise(r => setTimeout(r, 0)); };
const debounced = () => new Promise(r => setTimeout(r, 350));

async function open() {
    doc.body.innerHTML = '';
    pending.splice(0);
    BranchDiffModal.show(5, 'feature-x', () => {});
    const body = doc.querySelector('#branchDiffBody');
    for (let i = 0; i < 20 && !body.querySelector('.diff__entry-checkbox'); i++) await tick();
    return body;
}

/** @param requests 이 조작까지 나가 있어야 할 미리보기 요청 수 — 요청은 port 를 몇 번 거쳐 와서 정한 시간만으로는 온 것을 모른다. */
async function toggle(body, index, checked, requests) {
    const cb = body.querySelectorAll('.diff__entry-checkbox')[index];
    cb.checked = checked;
    // 항목 checkbox 손잡이는 this 로 자신을 읽는다 — 이 DOM 의 dispatch 는 this 를 묶지 않는다.
    cb.listeners.change.forEach(fn => fn.call(cb, { type: 'change', target: cb, currentTarget: cb, stopPropagation() {} }));
    await debounced();
    for (let i = 0; i < 200 && pending.length < requests; i++) await new Promise(r => setTimeout(r, 10));
}

const listedQuestions = body => {
    const section = body.querySelector('#evalCaseCascadeSection');
    return section ? section.querySelectorAll('li').map(li => li.textContent.match(/\bq\d+/)[0]) : null;
};

test('늦게 온 앞 선택의 미리보기는 지금 선택의 칸을 덮지 않는다', async () => {
    const body = await open();
    assert.deepEqual(listedQuestions(body), ['q1']);

    await toggle(body, 1, false, 1);
    await toggle(body, 0, false, 1);
    await toggle(body, 1, true, 2);
    assert.deepEqual(pending.map(p => p.args), [
        { op: 'test', test: 'evalCaseCascade', versionId: 5, entries: ['column:orders.a'] },
        { op: 'test', test: 'evalCaseCascade', versionId: 5, entries: ['column:orders.b'] }
    ]);

    pending[1].resolve(tested(affected(3)));
    await tick();
    pending[0].resolve(tested(affected(2)));
    await tick();

    assert.deepEqual(listedQuestions(body), ['q3']);
});

test('미리보기가 실패하면 앞 선택의 목록을 남기지 않는다', async () => {
    const body = await open();
    assert.deepEqual(listedQuestions(body), ['q1']);

    await toggle(body, 1, false, 1);
    pending[0].resolve(host.toolError('boom'));
    await tick();

    assert.equal(listedQuestions(body), null);
});
