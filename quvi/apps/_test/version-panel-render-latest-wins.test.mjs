// Purpose: incident — 2026-11 Version Panel 의 조작 뒤 새로고침이 이전 불러오기와 겹치면, 늦게 끝난 옛 불러오기가 화면을 덮어
// 방금 지운 Branch 가 목록에 남았다. 가장 나중에 시작한 render 의 자료만 화면에 선다.
// web_quvi src/test/js/version-panel-render-latest-wins.test.mjs 에서 옮김 — 흉내만 REST(listBranches) → 호스트의 tools/call
// (ReadVersions view branches 를 테스트가 붙잡았다 푼다).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage, serveVersions } from './versions-page.mjs';

const doc = await versionsPage({ search: '?tab=branches', t: k => k });
serveVersions({ history: [{ versionId: 1, version: 3 }] });

const branch = { versionId: 9, version: 4, branchName: 'gone-soon', createdBy: 'user1', createdAt: '2026-11-01T00:00:00', status: 'ACTIVE' };
let branches = [];
let release = null;
const served = host.tools.ReadVersions;
host.tools.ReadVersions = (args) => {
    if (args.view !== 'branches' || args.status !== 'ACTIVE' || !release) {
        return args.view === 'branches' ? { success: true, data: { body: { main: { versionId: 1 }, branches: args.status === 'ACTIVE' ? branches : [] } } } : served(args);
    }
    const rows = branches;
    return new Promise(r => release.push(() => r({ success: true, data: { body: { main: { versionId: 1 }, branches: rows } } })));
};

const { VersionPanel } = await import('../admin/version/version-panel.js');

test('옛 render 가 나중에 끝나도 새 render 의 자료를 덮어쓰지 않는다', async () => {
    await VersionPanel.init(null, 'user1');

    branches = [branch];
    release = [];
    const first = VersionPanel.render(null);
    await host.settle();
    branches = [];
    const second = VersionPanel.render(null);
    for (let i = 0; i < 20 && release.length < 2; i++) await new Promise(r => setTimeout(r, 0));
    assert.equal(release.length, 2, '두 render 모두 Branch 목록을 기다린다');

    release[1]();
    await second;
    release[0]();
    await first;
    release = null;

    const rows = doc.getElementById('vpRows').textContent;
    assert.ok(!rows.includes('gone-soon'), '지운 Branch 가 목록에 남지 않는다');
});
