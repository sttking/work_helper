// Purpose: invariant — 어드민 앱은 rebase 충돌을 읽기만 보인다: Pull Request 창의 충돌 목록 곁에 rebase 단추가 없고, rebase 가 충돌로
// 답하면 창은 열린 채 충돌을 고를 칸 없이 그리며 같은 rebase 를 다시 보내지 않는다. 앱이 보내는 rebase 는 resolutions 를 싣지 않는다
// — 필드마다 쪽을 고르는 일은 사람이 대화에서 시키고 에이전트가 한다.
// Rule: QAP-I8
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '', t: (key, ...args) => [key, ...args].join(' ') });
const toasts = [];
globalThis.SemanticUtils = { showAlert(msg, type) { toasts.push({ msg, type }); } };

const { BranchDiffModal, RebasePreviewModal } = await import('../admin/version/diff-modal.js');

const CONFLICTS = [{
    category: 'expression', name: 'net_sales', entryKey: 'expression:net_sales', conflictingFields: ['description'],
    fieldConflicts: [{ field: 'description', baseValue: 'a', mainValue: 'b', branchValue: 'c' }]
}];
const DIFF = { summary: { added: 1 }, entries: [{ category: 'expression', name: 'net_sales', status: 'ADDED' }] };

host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body:
    args.view === 'reviewStatus' ? { canMerge: false }
        : args.view === 'conflicts' ? { hasConflicts: true, conflicts: CONFLICTS, branchDiff: DIFF }
            : DIFF } });
host.tools.EditVersions = () => ({ success: true, data: { decidedBy: 'user1', decision: 'rebase',
    result: { status: 'needs_resolution', conflicts: CONFLICTS } } });

const topModal = () => doc.body.children[doc.body.children.length - 1];
// 창이 도는 것(검토 상태 polling 등)은 닫을 때 멈춘다 — 단언이 떨어져도 닫아야 node 가 끝난다.
const closeAfter = (t, modal) => t.after(() => { if (doc.contains(modal)) doc.dispatch('click', modal.querySelector('.diff-close-btn')); });
const rebases = () => host.calls.filter(c => c.name === 'EditVersions').map(c => c.arguments);

test('Pull Request 창은 충돌을 보이되 rebase 로 풀 단추를 두지 않는다', async (t) => {
    host.calls.length = 0;
    BranchDiffModal.show(5, 'feature-x', () => {});
    const modal = topModal();
    closeAfter(t, modal);
    await host.settle();

    const banner = modal.querySelector('.diff__conflict-banner');
    assert.ok(banner, 'the conflicts are shown');
    assert.match(banner.textContent, /net_sales/);
    // 원소를 단언 값에 싣지 않는다 — 떨어질 때 그 DOM 을 통째로 찍느라 멈춘다.
    assert.ok(!banner.querySelector('button'), 'no button beside the conflicts');
    assert.deepEqual(rebases(), []);
});

test('rebase 가 충돌로 답하면 창은 열린 채 충돌을 읽기만 보이고 같은 rebase 를 다시 보내지 않는다', async (t) => {
    host.calls.length = 0;
    toasts.length = 0;
    let succeeded = 0;
    RebasePreviewModal.show({ versionId: 5, branchName: 'feature-x', sourceVersionId: 1 }, 2, () => { succeeded++; });
    const modal = topModal();
    closeAfter(t, modal);
    await host.settle();

    const applyBtn = modal.querySelector('.rpm-apply-btn');
    assert.equal(applyBtn.disabled, false, 'the diff was read, so the rebase can be sent');
    await doc.dispatch('click', applyBtn);
    await host.settle();

    assert.deepEqual(rebases(), [{ op: 'rebaseBranch', versionId: 5 }]);
    assert.ok(doc.contains(modal));
    const banner = modal.querySelector('.diff__conflict-banner');
    assert.ok(banner, 'the conflicts are shown');
    assert.match(banner.textContent, /net_sales/);
    assert.ok(!modal.querySelector('input'), 'nothing to choose');
    assert.equal(applyBtn.disabled, true);
    assert.equal(succeeded, 0);
    assert.deepEqual(toasts, []);
});
