// Purpose: invariant — the handles that write to the Semantic Layer follow web_quvi's role rules once the host has told the
// person's roles: the explorer's edit buttons and Import Tables from DB stand for a Semantic Layer Editor (and the Approver and
// Maintainer above it), Merge to main for an Approver or Maintainer, Rebase for an Editor. With no roles told, nothing is hidden.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage, EXPLORER_MARKUP } from './explorer-page.mjs';

const BAR = '<select id="versionBarSelect"></select><span id="versionBarBadge" hidden></span>'
    + '<button id="versionBarRebase" hidden></button><button id="versionBarMerge" hidden></button>'
    + '<div id="slFrozenNotice" hidden></div>';
await explorerPage(BAR + EXPLORER_MARKUP, key => key);
const doc = globalThis.document;
globalThis.ConfirmDialog = { show: async () => true, discard: async () => true };

const { useRoles } = await import('../admin/core/roles.js');
const { VersionBar, openVersion } = await import('../admin/version/version-bar.js');

const MAIN = { versionId: 1, branchName: 'main', status: 'ACTIVE' };
// 연결이 선 Branch 는 main 1 이전에서 나왔다 — main 보다 뒤처졌다.
const BRANCH = { versionId: 5, branchName: 'b-work', status: 'ACTIVE', sourceVersionId: 0 };
host.tools.ReadVersions = (args) => ({ success: true, data: { view: 'branches', body: args.view === 'activeBranch' ? { versionId: 5 } : {
    main: MAIN, branches: [BRANCH].filter(b => b.status === args.status) } } });
host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 9, versionId: 5, name: 'orders' }] });

async function openAs(roles) {
    useRoles(roles);
    const v = await VersionBar.refresh();
    let editable = null;
    await openVersion(v, (e) => { editable = e; });
    await host.settle();
    return {
        editable,
        merge: !doc.getElementById('versionBarMerge').hidden,
        rebase: !doc.getElementById('versionBarRebase').hidden
    };
}

test('Auditor 는 Semantic Layer 를 읽기만 한다 — 편집·merge·rebase 손잡이가 없다', async () => {
    assert.deepEqual(await openAs(['AUDITOR']), { editable: false, merge: false, rebase: false });
});

test('Universe Admin 도 Editor 가 아니면 Branch 에 쓰는 손잡이가 없다(quvi 가 거절한다)', async () => {
    assert.deepEqual(await openAs(['UNIVERSE_ADMIN', 'SYSTEM_ADMIN']), { editable: false, merge: false, rebase: false });
});

test('Editor 는 고치고 rebase 하되 merge 는 Approver 의 몫이다', async () => {
    assert.deepEqual(await openAs(['SL_EDITOR']), { editable: true, merge: false, rebase: true });
});

test('Approver·Maintainer 는 사다리 아래 Editor 의 손잡이까지 갖는다', async () => {
    assert.deepEqual(await openAs(['SL_APPROVER']), { editable: true, merge: true, rebase: true });
    assert.deepEqual(await openAs(['SL_MAINTAINER']), { editable: true, merge: true, rebase: true });
});

test('호스트가 역할을 말하지 않았으면 아무 손잡이도 감추지 않는다', async () => {
    assert.deepEqual(await openAs(undefined), { editable: true, merge: true, rebase: true });
});

test('[+ New Branch] 는 Editor 에게만 선다', async () => {
    const { Versions } = await import('../admin/version/versions.js');
    const button = () => doc.getElementById('vpNewBranchBtn');
    doc.body.insertAdjacentHTML('beforeend', '<button id="vpNewBranchBtn"></button>');
    useRoles(['AUDITOR']);
    Versions.mount();
    assert.equal(button().hidden, true);
    useRoles(['SL_MAINTAINER']);
    Versions.mount();
    assert.equal(button().hidden, false);
});
