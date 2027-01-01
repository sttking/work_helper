// Purpose: incident — 2026-12 Version 화면 Branch 목록(1280 폭)에서 기준·작성자·일시·관리 칸이 폭을 다 가져가 메시지 칸이
// 세 글자 폭으로 눌려, 무엇을 하려던 Branch 인지 줄마다 마우스를 올려야 읽혔다(#9993). 메시지는 칸을 따로 두지 않고 Branch 이름
// 아래 줄에 서며(닫힌 Branch 줄처럼), 그 칸은 최소 폭을 가져 nowrap 칸들에 눌리지 않는다.
// web_quvi src/test/js/version-branch-message-cell.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call(ReadVersions 의 view).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { versionsPage, serveVersions } from './versions-page.mjs';

const doc = await versionsPage({ search: '?tab=branches', t: k => k });
serveVersions({
    history: [{ versionId: 1, version: 3 }],
    branches: [
        { versionId: 5, branchName: 'user1-fix', sourceVersionId: 1, status: 'ACTIVE', message: 'Revenue metric 정의 수정',
          createdBy: 'user1', createdAt: '2026-12-01T09:00:00', names: { user1: 'User 1' } }
    ]
});

const { VersionPanel } = await import('../admin/version/version-panel.js');
await VersionPanel.init(null, 'user1');

test('메시지는 따로 칸을 두지 않고 Branch 이름 아래 줄에 선다', () => {
    const heads = [...doc.getElementById('vpHead').querySelectorAll('th')].map(th => th.textContent);
    assert.equal(heads.indexOf('sl_version.panel.col.message'), -1, heads.join(','));
    const cells = doc.getElementById('vpRows').querySelector('tr').querySelectorAll('td');
    assert.equal(cells.length, heads.length, heads.join(','));
    const name = cells[heads.indexOf('sl_version.panel.col.branch')];
    assert.ok(name.textContent.includes('user1-fix'), name.outerHTML);
    assert.ok(name.querySelector('.sg__version-message').textContent.includes('Revenue metric'), name.outerHTML);
});

test('이름·메시지 칸은 최소 폭을 가져 nowrap 칸들에 밀려 두세 글자로 눌리지 않는다', () => {
    const heads = [...doc.getElementById('vpHead').querySelectorAll('th')].map(th => th.textContent);
    const name = doc.getElementById('vpRows').querySelector('tr').querySelectorAll('td')[heads.indexOf('sl_version.panel.col.branch')];
    assert.ok(name.classList.contains('cell-wrap'), name.outerHTML);
    assert.ok(name.classList.contains('cell-wrap--min'), name.outerHTML);
});
