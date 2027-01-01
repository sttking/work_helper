// Purpose: incident — 2026-12 Version 화면 Branch 목록에서 지금 쓰는 Branch 줄이 다른 줄과 똑같이 서서 어느 줄인지 머리줄과 이름을
// 맞대 봐야 했고, 그 Branch 를 지울 때 확인 창이 어느 Branch 인지도, 지우면 main 으로 돌아간다는 것도 말하지 않았다(#9270). 지금 쓰는
// 줄에는 표시가 서고, 삭제 확인은 이름을 말하며 그 줄이면 main 으로 돌아감을 덧붙인다.
// web_quvi src/test/js/version-panel-active-branch-row.test.mjs 에서 옮김 — 흉내만 REST(listBranches·getActiveBranch) → 호스트의
// tools/call(ReadVersions view branches·activeBranch). [전환] 단추 줄은 뺐다 — 앱은 연결을 옮기지 못해 그 단추가 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage, serveVersions } from './versions-page.mjs';

const doc = await versionsPage({ search: '?tab=branches' });
const asked = [];
globalThis.ConfirmDialog = { show: async message => { asked.push(message); return false; } };

let pinned;
serveVersions({
    history: [{ versionId: 1, version: 3 }],
    branches: [
        { versionId: 5, branchName: 'user1-fix', sourceVersionId: 1, status: 'ACTIVE' },
        { versionId: 6, branchName: 'user1-other', sourceVersionId: 1, status: 'ACTIVE' }
    ],
    pinned: () => pinned
});

const { VersionPanel } = await import('../admin/version/version-panel.js');
const { VersionBar } = await import('../admin/version/version-bar.js');

const deleteBtn = id => doc.querySelector('#vpRows .sg-close-branch-btn[data-version-id="' + id + '"]');
const rowOf = id => deleteBtn(id).closest('tr');

async function standOn(versionId) {
    pinned = versionId;
    await VersionBar.refresh();
    await VersionPanel.render(null);
}

test('지금 쓰는 Branch 줄에는 표시가 서고 다른 줄에는 서지 않는다', async () => {
    pinned = 5;
    await VersionPanel.init(null, 'user1');
    await standOn(5);

    assert.ok(rowOf(5).innerHTML.includes('sl_version.panel.inUse'));
    assert.ok(!rowOf(6).innerHTML.includes('sl_version.panel.inUse'));
    assert.equal(doc.querySelector('#vpRows .sg-checkout-btn'), null, '[전환] 은 없다 — 연결을 옮기는 도구가 없다');
});

test('지금 쓰는 Branch 를 지우는 확인은 이름과 main 으로 돌아감을 말한다', async () => {
    await standOn(5);
    asked.length = 0;
    deleteBtn(5).click();
    await host.settle();

    assert.deepEqual(asked, ['sl_version.panel.deleteBranchConfirm|user1-fix sl_version.panel.deleteActiveBranchNote']);
});

test('다른 Branch 를 지우는 확인은 이름만 말한다', async () => {
    await standOn(5);
    asked.length = 0;
    deleteBtn(6).click();
    await host.settle();

    assert.deepEqual(asked, ['sl_version.panel.deleteBranchConfirm|user1-other']);
});

test('main 에 서 있으면 어느 줄에도 표시가 서지 않는다', async () => {
    await standOn(1);

    assert.ok(!doc.getElementById('vpRows').innerHTML.includes('sl_version.panel.inUse'));
});
