// Purpose: incident — 2026-11-26 Users Version 기록이 없을 때 빈 상태 문구가 표 wrapper 의 형제로 서서 admin-list 의 빈 목록 규칙이
// 닿지 않아, 머리줄 아래 300px 가 비고 문구는 표 바닥에 붙었다(#8149, UX-1126-20). 빈 상태 문구는 표 wrapper 의 직계다.
// web_quvi src/test/js/checkpoint-versions-empty-under-header.test.mjs 에서 옮김 — 앱에는 Users Version 이 없어 같은 화면 부품의
// Resources 사슬로 잰다. 흉내만 REST → 호스트의 tools/call(ReadResources area resourcesVersions).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, rv, resourcesVersionsPage } from './resources-versions-page.mjs';

rv.list = () => ({ total: 0, items: [] });

const { doc, screen } = await resourcesVersionsPage();
await screen.open();
await host.settle();

test('기록이 없을 때 보이는 빈 상태 문구는 표 wrapper 의 직계라 스크롤 상자를 늘리지 않는 규칙이 닿는다', () => {
    const empty = doc.querySelector('[data-cv="empty"]');
    assert.ok(!empty.hidden, empty.outerHTML);
    assert.ok(empty.classList.contains('admin-table-empty'), empty.outerHTML);
    assert.ok(empty.parentElement.classList.contains('admin-table-wrapper'), empty.parentElement.outerHTML);
});
