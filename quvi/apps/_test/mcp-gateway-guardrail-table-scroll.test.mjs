// Purpose: incident — 2026-11-20 Guardrail 의 Policies·Events 판이 admin-list__panel 이 아니어서 표 높이 전체로 늘어났고, 표 대신
// 화면 루트가 스크롤해 표를 내리면 열 머리와 탭이 함께 올라갔다(#5730). 표를 품은 부분 탭 판은 탭 판 바로 아래의 판이어야
// 조건 줄은 서고 표만 스크롤한다 — Tool Policy·호출 기록 탭과 같다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 마크업은 앱 index.html 의 mcp-gateway-content 뿌리다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { screenMarkup } from './curation-page.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = screenMarkup('mcp-gateway-content');

test('표를 품은 Guardrail 부분 탭 판은 Guardrail 탭 판 바로 아래의 admin-list__panel 이다', () => {
    const withTable = doc.querySelectorAll('[data-gpanel]').filter(p => p.querySelector('.admin-table-wrapper'));
    assert.deepEqual(withTable.map(p => p.getAttribute('data-gpanel')), ['policies', 'probes', 'examples', 'events']);
    for (const p of withTable) {
        const name = p.getAttribute('data-gpanel');
        assert.ok(p.classList.contains('admin-list__panel'), `${name}: admin-list__panel`);
        assert.ok(p.parentElement.classList.contains('admin-list__panel'), `${name}: directly under the Guardrail tab panel`);
    }
});
