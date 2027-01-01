// Purpose: incident — 2026-12 창을 여는 단추를 두 번 누르면 창이 떴다가 바로 닫혔다: 첫 누름이 연 창의 배경이 단추를 덮어, 둘째 누름이
// 배경을 누르고 뗀 것이 된다. 두 번 누르기의 둘째 누름은 닫으라는 손짓이 아니다 — 배경으로 닫는 창은 모두 그대로 남고, 배경을 한 번
// 누르고 떼면 닫히며, 안에서 누른 끌기를 배경에서 떼면 닫히지 않는다.
// Rule: UX-I25
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '' });
globalThis.requestAnimationFrame = () => 0;
globalThis.window.removeEventListener = () => {};
await import('../admin/shared/escape.js');
await import('../admin/shared/confirm-dialog.js');
const { ConfirmDialog, PromptDialog } = globalThis;
const { SlModal } = await import('../admin/core/sl-modal.js');
const { forkOnFirstWrite } = await import('../admin/core/branch-write.js');
const { formModal, textModal, listModal } = await import('../admin/shared/ops-common.js');
const { openTestModal } = await import('../admin/sections/access-rule-editor.js');
const { BranchDiffModal, CommitDiffModal, RebasePreviewModal } = await import('../admin/version/diff-modal.js');
const { ExportDialog } = await import('../admin/version/export-dialog.js');

host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body:
    args.view === 'reviewStatus' ? { canMerge: true }
        : args.view === 'conflicts' ? { branchDiff: { summary: {}, entries: [] } } : { summary: {}, entries: [] } } });

const WINDOWS = {
    'Semantic Layer 편집 창': () => { SlModal.show({ title: 'Edit', fields: [{ name: 'name', label: 'Name' }], onSave: async () => {} }); },
    '폼 창': () => { formModal({ title: 'Edit', fields: [{ key: 'name', label: 'Name', type: 'text' }], values: { name: 'a' } }); },
    '글 창': () => { textModal({ title: 'Result', text: 'x' }); },
    '목록 창': () => { listModal({ title: 'Items', render: () => '<p>x</p>', onAction: async () => {} }); },
    '확인 창': () => { ConfirmDialog.show('Delete?'); },
    '이름 창': () => { PromptDialog.show('Name'); },
    'Access Rule 창': () => { openTestModal({ titleHtml: 'Access Rule', bodyHtml: '<p>x</p>', closeLabel: 'Close', footerRightHtml: '' }); },
    '새 Branch 창': () => { forkOnFirstWrite(); },
    'Branch Diff 창': () => { BranchDiffModal.show(5, 'feature-x', () => {}); },
    'Commit Diff 창': () => { CommitDiffModal.show(1, 2, 'v2'); },
    'Rebase 미리보기 창': () => { RebasePreviewModal.show({ versionId: 5, branchName: 'feature-x', sourceVersionId: 1 }, 2, () => {}); },
    'Export 창': () => { ExportDialog.show(3, 'v3'); }
};

const standing = el => doc.contains(el) && !/--closing/.test(el.className);

/** 누름 하나 — 브라우저는 두 번 누르기의 둘째 누름에 detail 2 를 싣는다. */
async function press(from, to, detail) {
    await doc.dispatch('mousedown', from, { detail });
    await doc.dispatch('click', to, { detail });
    await host.settle();
}

for (const [name, open] of Object.entries(WINDOWS)) {
    test(name + ' — 두 번 누르기의 둘째 누름과 안에서 시작한 끌기로는 닫히지 않고, 배경을 한 번 누르면 닫힌다', async (t) => {
        open();
        const overlay = doc.body.children[doc.body.children.length - 1];
        t.after(() => overlay.remove());
        await host.settle();

        await press(overlay, overlay, 2);
        assert.ok(standing(overlay), 'the second press of a double click');

        await press(overlay.children[0], overlay, 1);
        assert.ok(standing(overlay), 'a drag that began inside');

        await press(overlay, overlay, 1);
        assert.ok(!standing(overlay), 'one press on the backdrop');
    });
}
