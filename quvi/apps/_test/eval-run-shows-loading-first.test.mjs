// Purpose: incident — web_quvi eval-run-shows-loading-first 이식. 2026-12-14: Eval Run 상세가 읽는 동안 점수는 '–', 표는 행이
// 없는 머리뿐이라 결과가 없는 run 처럼 읽혔다(#10367). 읽기 전에는 점수 자리와 표 자리에 불러오는 표시가 서고, 읽고 나면 점수와 행으로
// 바뀐다. 읽지 못하면 그 자리를 비우고 까닭을 말한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runPage, settle } from './eval-page.mjs';

let release;
const gate = new Promise(r => { release = r; });
// summary 는 열어 줄 때까지 붙들고, 열어 주면 짝지은 행 읽기는 거절된다 — 읽지 못한 자리가 비워지는지도 본다.
const { doc } = await runPage({ summary: async () => {
    await gate;
    return { id: 7, status: 'COMPLETED', totalCount: 2, passCount: 1, failCount: 1 };
} });

test('읽는 동안 점수와 표 자리에 불러오는 표시가 서고, 읽지 못하면 그 자리를 비우고 까닭을 말한다', async () => {
    const body = doc.getElementById('evalRunBody');
    assert.ok(doc.getElementById('evalRunScore').querySelector('.loading-status'), '점수 자리에 불러오는 표시');
    assert.ok(body.querySelector('.loading-row'), '표 자리에 불러오는 표시');
    assert.equal(body.querySelector('.loading-row td').getAttribute('colspan'), '7', '표 머리의 칸 수만큼');

    release();
    await settle();
    assert.equal(body.querySelector('.loading-row'), null);
    assert.equal(doc.getElementById('evalRunEmpty').hidden, false);
    assert.match(doc.getElementById('evalRunEmptyText').textContent, /eval_result\.detail\.failed refused/);
    assert.match(doc.getElementById('evalRunScore').textContent, /1/);
});
