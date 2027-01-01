// Purpose: incident — 2026-12 Version 화면에서 새 Branch 를 만들어도 머리줄은 앞 Branch 를 가리킨 채라, 이어서 고친 것이 그 Branch 에
// 쌓였다. main 끝에서 만든 Branch 가 지금 Branch 가 되고, 알림이 그 이름과 전환을 말하며, 머리줄이 다시 읽는다.
// web_quvi src/test/js/version-panel-new-branch-becomes-active.test.mjs 에서 옮김 — 흉내만 REST(createBranch + active-branch 포인터
// 옮기기) → 호스트의 tools/call(CreateBranch 하나가 만들고 연결을 옮긴다). 「과거 commit 에서」 줄은 뺐다(도구가 받지 않아 앱에 그
// 단추가 없다). 「포인터를 못 옮기면」 줄은 「연결이 이미 Branch 위라 만들지 않았다」 로 바뀌었다 — 도구가 그때 만들지 않고 그 Branch 를
// 말한다.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage, serveVersions } from './versions-page.mjs';

await versionsPage({ search: '?tab=branches' });
let alerts = [];
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push({ msg, type }) };
serveVersions({ history: [{ versionId: 1, version: 3 }], pinned: 1 });

const { SlModal } = await import('../admin/core/sl-modal.js');
const { VersionPanel } = await import('../admin/version/version-panel.js');

let form;
SlModal.show = opts => { form = opts; };

const created = [];
let answer;
host.tools.CreateBranch = (args) => { created.push(args); return answer; };
const barReads = () => host.calls.filter(c => c.name === 'ReadVersions' && c.arguments.view === 'branches').length;

beforeEach(() => {
    alerts = [];
    created.length = 0;
    form = null;
});

test('main 끝에서 만든 Branch 가 지금 Branch 가 되고 알림이 그 이름과 전환을 말한다', async () => {
    answer = { success: true, data: { created: true, branch: 'user1-fix', message: 'created' } };
    await VersionPanel.init(null, 'user1');
    const before = barReads();
    VersionPanel.createBranch(null);
    await form.onSave({ branchName: ' user1-fix ', message: '' });
    await host.settle();

    assert.deepEqual(created, [{ name: 'user1-fix' }]);
    assert.deepEqual(alerts, [{ msg: 'sl_version.panel.branchCreated|user1-fix sl_version.panel.branchNowActive', type: 'success' }]);
    assert.ok(barReads() > before, '머리줄이 옮긴 연결을 다시 읽는다');
});

test('연결이 이미 Branch 위라 만들지 않았으면 그 말을 창에 띄우고 만들었다고 말하지 않는다', async () => {
    answer = { success: true, data: { created: false, branch: 'other', message: 'Already on Branch other' } };
    await VersionPanel.init(null, 'user1');
    VersionPanel.createBranch(null);
    await assert.rejects(form.onSave({ branchName: 'user1-fix', message: 'why' }), /Already on Branch other/);

    assert.deepEqual(created, [{ name: 'user1-fix', description: 'why' }]);
    assert.deepEqual(alerts, []);
});

test('이름이 비면 만들지 않고 이름 칸을 짚어 거절한다', async () => {
    await VersionPanel.init(null, 'user1');
    VersionPanel.createBranch(null);
    await assert.rejects(form.onSave({ branchName: '  ', message: '' }), err => err.field === 'branchName');

    assert.deepEqual(created, []);
});
