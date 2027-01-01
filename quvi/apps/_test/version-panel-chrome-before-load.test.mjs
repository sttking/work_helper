// Purpose: incident — 2026-12 Version 화면은 목록을 읽는 동안 고른 탭이 없고 보기 칸(전체·30일·90일)이 비어 있다가, 읽기가
// 끝나며 보기 칸이 끼어들어 검색칸·[검색]·[초기화]가 오른쪽으로 밀렸다(#9860). 탭 선택과 보기 칸은 읽기 전에 선다.
// web_quvi src/test/js/version-panel-chrome-before-load.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call. 보기 칸에서
// 「내 Branch」 는 내 userId 를 알 때만 선다(앱은 내 PR 의 이름표로 안다) — 여기서는 init 이 준 userId 로 안다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { versionsPage, serveVersions } from './versions-page.mjs';

const doc = await versionsPage({ search: '?tab=branches&view=closed', t: k => k });
let release;
const held = new Promise(r => { release = r; });
serveVersions({
    main: { versionId: 1 },
    branches: [{ versionId: 8, version: 4, branchName: 'old', createdBy: 'user1', sourceVersionId: 1, status: 'CLOSED' }]
});
// 이력이 늦게 온다 — 다른 읽기는 바로 온다.
const { host } = await import('./fake-host.mjs');
const served = host.tools.ReadVersions;
host.tools.ReadVersions = async (args) => {
    if (args.view === 'history') return { success: true, data: { body: await held.then(() => [{ versionId: 1, version: 1, message: 'init', createdBy: 'user1' }]) } };
    return served(args);
};

const { VersionPanel } = await import('../admin/version/version-panel.js');
const opened = VersionPanel.init(null, 'user1');
await new Promise(r => setTimeout(r, 0));

const active = () => Array.from(doc.querySelectorAll('#versionsTabs [data-tab]'))
    .filter(a => a.getAttribute('aria-selected') === 'true').map(a => a.dataset.tab);
const views = () => Array.from(doc.querySelectorAll('#vpView [data-view]')).map(a => a.dataset.view);

test('읽는 동안 주소의 탭이 골라져 있고 그 탭의 보기 칸이 서 있다', () => {
    assert.deepEqual(active(), ['branches']);
    assert.deepEqual(views(), ['', 'mine', 'behind', 'closed']);
    assert.ok(doc.querySelector('#vpView [data-view="closed"]').className.includes('segmented__option--active'));
});

test('읽기 전에는 닫힌 Branch 수 자리를 두되 0 으로 적지 않고, 읽은 뒤에 적는다', async () => {
    const closedCount = () => doc.querySelector('#vpView [data-closed-count]');
    assert.ok(closedCount(), '건수 자리가 처음부터 있어 읽은 뒤 칸 폭이 크게 바뀌지 않는다');
    assert.notEqual(closedCount().textContent, '0');
    release();
    await opened;
    assert.equal(closedCount().textContent, '1');
    assert.deepEqual(active(), ['branches']);
});
