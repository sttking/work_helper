// Purpose: invariant — 어드민 앱의 Pull Request 창은 merge 검증(Branch 가 새로 들이는 오류·경고)을 읽지도 그리지도 않는다. 사람이 채팅에서
// merge 를 맡기면 카드가 그 목록을 보인다.
// Rule: QAP-I8
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '', t: (key, ...args) => [key, ...args].join(' ') });

const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { BranchDiffModal } = await import('../admin/version/diff-modal.js');

host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body: args.view === 'reviewStatus' ? { canMerge: true } : {
    hasConflicts: false,
    branchDiff: { summary: { added: 1 }, entries: [{ category: 'expression', name: 'net_sales', status: 'ADDED' }] }
} } });

test('Pull Request 창은 merge 검증을 묻지 않고 그 칸도 그리지 않는다', async (t) => {
    host.calls.length = 0;
    BranchDiffModal.show(5, 'feature-x', () => {});
    const modal = doc.body.children[doc.body.children.length - 1];
    t.after(() => { if (doc.contains(modal)) doc.dispatch('click', modal.querySelector('.diff-close-btn')); });
    await host.settle();

    assert.ok(modal.querySelector('.diff__entry'), 'the diff is drawn');
    // 검증은 EditVersions op test 로 읽을 수 있지만 창은 부르지 않는다 — 창이 여는 것은 읽기뿐이다.
    assert.deepEqual(host.calls.filter(c => c.name === 'EditVersions'), []);
    assert.equal(modal.querySelector('#mergeValidationSection'), null);
    assert.equal(SemanticLayerAPI.previewMergeValidation, undefined);
});
