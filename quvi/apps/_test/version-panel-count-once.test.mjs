// Purpose: refactor-safety — Version 화면의 이력·Branch 건수는 탭 줄 한 곳에만 선다. 조건 줄의 건수는 검색·보기로 좁혔을 때만
// 서서 걸린 수를 말하고, 닫힌 Branch 보기는 그 보기 칸이 건수를 이미 말하므로 검색 없이는 서지 않는다.
// web_quvi src/test/js/version-panel-count-once.test.mjs 에서 옮김 — 흉내만 REST 함수 → 호스트의 tools/call(ReadVersions 의 view).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { versionsPage, serveVersions } from './versions-page.mjs';

const doc = await versionsPage({ search: '?tab=history', t: k => k });
serveVersions({
    history: [
        { versionId: 3, version: 3, message: 'Revenue metric 정의 수정', createdBy: 'user1', createdAt: '2026-11-19T14:32:00' },
        { versionId: 2, version: 2, message: 'Order 테이블 추가', createdBy: 'user1', createdAt: '2026-11-18T09:00:00' },
        { versionId: 1, version: 1, message: 'init', createdBy: 'user1', createdAt: '2026-11-17T09:00:00' }
    ],
    branches: [
        { versionId: 8, version: 4, branchName: 'old', createdBy: 'user1', sourceVersionId: 1, status: 'CLOSED' },
        { versionId: 9, version: 5, branchName: 'draft', createdBy: 'user1', sourceVersionId: 3, status: 'ACTIVE' }
    ]
});

const { VersionPanel } = await import('../admin/version/version-panel.js');
await VersionPanel.init(null, 'user1');

const wrap = () => doc.getElementById('vpCountWrap');
const search = async q => { doc.getElementById('vpSearch').value = q; await doc.getElementById('vpSearchBtn').click(); };

test('좁히지 않으면 건수는 탭 줄에만 선다', () => {
    assert.equal(doc.querySelector('[data-tab-count="history"]').textContent, '3');
    assert.equal(wrap().hidden, true);
});

test('검색으로 좁히면 조건 줄에 걸린 수가 서고, 초기화하면 걷힌다', async () => {
    await search('Revenue');
    assert.equal(wrap().hidden, false);
    assert.equal(doc.getElementById('vpCount').textContent, '1');
    assert.equal(doc.querySelector('[data-tab-count="history"]').textContent, '3');
    await doc.getElementById('vpResetBtn').click();
    assert.equal(wrap().hidden, true);
});

test('닫힌 Branch 보기는 검색을 걸 때만 걸린 수를 세운다', async () => {
    await doc.querySelector('[data-tab="branches"]').click();
    assert.equal(wrap().hidden, true);
    await doc.querySelector('#vpView [data-view="closed"]').click();
    assert.equal(wrap().hidden, true, '닫힌 것의 건수는 보기 칸이 말한다');
    await search('old');
    assert.equal(wrap().hidden, false);
    assert.equal(doc.getElementById('vpCount').textContent, '1');
});
