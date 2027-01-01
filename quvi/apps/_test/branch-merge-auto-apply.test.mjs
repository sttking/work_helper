// Purpose: invariant — 병합 창은 Retrieval 가중치에 관여하지 않는다. 병합 전에는 아무것도 재지 않고, merge 가 끝나면 창이 곧바로
// 닫힌다 — 새 main 의 가중치는 서버가 다시 재고 스스로 적용하므로 기다릴 단계가 없다. merge 가 도는 사이 창이 이미 닫혔어도
// 뒤의 화면은 새로 고친다.
// Rule: SLR-C17
// web_quvi src/test/js/branch-merge-auto-apply.test.mjs 에서 옮김 — 흉내만 REST(checkConflicts·getReviewStatus·mergeBranch) → 호스트의
// tools/call(ReadVersions view conflicts·reviewStatus, EditVersions op merge 를 사람이 카드에서 고른 뒤의 답).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '', t: (key, ...args) => [key, ...args].join(' ') });
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { BranchDiffModal } = await import('../admin/version/diff-modal.js');

const BRANCH = 5;
const NEW_MAIN = 9;
let settleMerge = null;
const merges = [];

host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body: args.view === 'reviewStatus' ? { canMerge: true } : {
    hasConflicts: false,
    branchDiff: { summary: { added: 1 }, entries: [{ category: 'expression', name: 'net_sales', status: 'ADDED' }] }
} } });
host.tools.EditVersions = (args) => { merges.push(args); return new Promise(resolve => { settleMerge = resolve; }); };

const tick = () => new Promise(r => setTimeout(r, 0));

async function openAndMerge() {
    settleMerge = null;
    merges.length = 0;
    let refreshed = 0;
    BranchDiffModal.show(BRANCH, 'feature-x', () => { refreshed++; });
    const modal = doc.body.children[doc.body.children.length - 1];
    for (let i = 0; i < 5; i++) await tick();
    const mergeBtn = modal.querySelector('.branch-merge-btn');
    assert.equal(mergeBtn.disabled, false, 'the merge button is enabled once the diff and review are loaded');
    await doc.dispatch('click', mergeBtn);
    await host.settle();
    assert.ok(settleMerge, 'the merge is running');
    assert.deepEqual(merges, [{ op: 'merge', versionId: BRANCH }], '고른 것이 전부면 entries 없이 merge');
    return {
        modal,
        refreshed: () => refreshed,
        isOpen: () => doc.contains(modal),
        finishMerge: async () => {
            settleMerge({ success: true, data: { decidedBy: 'user1', decision: 'merge', result: { versionId: NEW_MAIN, version: 3 } } });
            for (let i = 0; i < 5; i++) await tick();
            await host.settle();
        }
    };
}

test('병합 창에는 Retrieval 가중치를 재거나 읽는 길이 없다', () => {
    for (const name of ['retrievalTuneLatest', 'retrievalTunePoll', 'retrievalTuneRetry',
        'retrievalTuneApprove', 'retrievalTuneDismiss']) {
        assert.equal(SemanticLayerAPI[name], undefined, name);
    }
});

test('merge 가 끝나면 창이 곧바로 닫히고 측정 단계가 서지 않는다', async () => {
    const m = await openAndMerge();
    await m.finishMerge();
    assert.equal(m.isOpen(), false);
    assert.equal(m.refreshed(), 1);
    assert.equal(m.modal.querySelector('#branchMergeTuning'), null);
});

test('merge 가 도는 사이 창을 닫았어도 뒤의 화면은 새로 고친다', async () => {
    const m = await openAndMerge();
    doc.dispatch('click', m.modal.querySelector('.diff-close-btn'));
    assert.equal(m.isOpen(), false);
    await m.finishMerge();
    assert.equal(m.refreshed(), 1, 'the panel behind still refreshes');
});
