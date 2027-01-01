// Purpose: invariant — Version 화면의 읽는 창(Branch Diff·Commit Diff·Rebase 미리보기·Export)은 편집 창처럼 Esc 로 닫힌다. Esc 하나는
// 맨 위 창 하나만 닫는다: 위에 다른 창이 떠 있거나 다른 칸이 먼저 쓴 Esc 면 아래 창은 남는다. merge·내려받기가 도는 사이의 Esc 는 ×
// 와 같다. 닫힌 창은 document 에 키 손잡이를 남기지 않는다.
// Rule: UX-I25
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '' });
const { SlModal } = await import('../admin/core/sl-modal.js');
const { BranchDiffModal, CommitDiffModal, RebasePreviewModal } = await import('../admin/version/diff-modal.js');
const { ExportDialog } = await import('../admin/version/export-dialog.js');

const DIFF = { summary: { added: 1 }, entries: [{ category: 'expression', name: 'net_sales', status: 'ADDED' }] };
host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body:
    args.view === 'reviewStatus' ? { canMerge: true } : args.view === 'conflicts' ? { branchDiff: DIFF } : DIFF } });

const WINDOWS = {
    'Branch Diff': () => { BranchDiffModal.show(5, 'feature-x', () => {}); },
    'Commit Diff': () => { CommitDiffModal.show(1, 2, 'v2'); },
    'Rebase 미리보기': () => { RebasePreviewModal.show({ versionId: 5, branchName: 'feature-x', sourceVersionId: 1 }, 2, () => {}); },
    'Export': () => { ExportDialog.show(3, 'v3'); }
};

const topModal = () => doc.body.children[doc.body.children.length - 1];
const keyListeners = () => (doc.listeners.keydown || []).length;
const esc = async (extra) => { await doc.dispatch('keydown', doc.body, { key: 'Escape', ...extra }); await host.settle(); };

beforeEach(() => { doc.body.innerHTML = ''; });

for (const [name, open] of Object.entries(WINDOWS)) {
    test(name + ' 창은 Esc 로 닫히고 키 손잡이를 남기지 않는다', async () => {
        const before = keyListeners();
        open();
        const modal = topModal();
        await host.settle();
        await esc({ defaultPrevented: true });
        assert.ok(doc.contains(modal), 'an Esc something else already used');

        await esc();
        assert.ok(!doc.contains(modal));
        assert.equal(keyListeners(), before);
    });

    test(name + ' 창 위에 편집 창이 있으면 Esc 하나에 편집 창만 닫힌다', async () => {
        open();
        const below = topModal();
        await host.settle();
        const above = SlModal.show({ title: 'New', fields: [{ name: 'title', label: 'Title' }], onSave: async () => {} });

        await esc();
        assert.ok(!doc.contains(above));
        assert.ok(doc.contains(below), 'one Esc closes one window');

        await esc();
        assert.ok(!doc.contains(below));
    });
}

test('× 로 닫은 창도 키 손잡이를 남기지 않는다', async () => {
    const before = keyListeners();
    for (const open of Object.values(WINDOWS)) {
        open();
        const modal = topModal();
        await host.settle();
        assert.equal(keyListeners(), before + 1);
        await doc.dispatch('click', modal.querySelector('.modal__close'));
        assert.equal(keyListeners(), before);
    }
});

test('merge 가 도는 사이의 Esc 는 × 처럼 창을 닫고, merge 가 끝나면 뒤의 화면을 새로 고친다', async () => {
    let finish;
    host.tools.EditVersions = () => new Promise(resolve => { finish = resolve; });
    const refreshed = [];
    BranchDiffModal.show(5, 'feature-x', (what) => { refreshed.push(what); });
    const modal = topModal();
    await host.settle();
    doc.dispatch('click', modal.querySelector('.branch-merge-btn'));
    while (!finish) await new Promise(r => setTimeout(r, 0));

    await doc.dispatch('keydown', doc.body, { key: 'Escape' });
    assert.ok(!doc.contains(modal));

    finish({ success: true, data: { decidedBy: 'user1', decision: 'merge', result: { versionId: 9, version: 3 } } });
    await host.settle();
    assert.deepEqual(refreshed, ['merged']);
});
