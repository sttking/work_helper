// Purpose: incident — web_quvi eval-runs-shows-loading-first 이식. 2026-12-14: Eval Runs 목록이 읽는 동안 건수 칸은
// '—'(모두 — 건), 표는 머리만 있는 빈 표로 서서 Eval Run 이 하나도 없는 것처럼 읽혔다(#10367). 읽기 전에는 건수 자리와 표 자리에
// 불러오는 표시가 서고, 읽고 나면 건수와 행으로 바뀐다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { evalPage, RUNS_ROOT, serveEval, serveVersion, settle } from './eval-page.mjs';

const { doc } = await evalPage({ root: RUNS_ROOT, address: '/admin/eval/runs' });
serveVersion();
let release;
const gate = new Promise(r => { release = r; });
serveEval({ runPage: async () => {
    await gate;
    return { content: [{ id: 7, status: 'COMPLETED', totalCount: 3, passCount: 1, triggeredBy: 'user1' }],
        totalElements: 1, totalPages: 1, triggeredByOptions: [] };
} });
const { EvalRuns } = await import('../admin/eval/eval-runs.js');
EvalRuns.mount();
const opened = EvalRuns.open();
await settle();

test('읽는 동안 건수 칸과 표 자리에 불러오는 표시가 서고, 읽고 나면 건수와 행으로 바뀐다', async () => {
    const count = doc.getElementById('evalRunsCount');
    const body = doc.getElementById('evalRunsBody');
    assert.ok(count.querySelector('.loading-status'), '건수 자리에 불러오는 표시');
    assert.ok(count.querySelector('strong .loading-status'), '숫자 자리(폭을 잡는 strong) 안에서 — 로 그리지 않고 불러오는 중으로 선다');
    assert.ok(body.querySelector('.loading-row'), '표 자리에 불러오는 표시');
    assert.equal(body.querySelector('.loading-row td').getAttribute('colspan'), '5', '표 머리의 칸 수만큼');

    release();
    await opened;
    await settle();
    assert.equal(count.querySelector('.loading-status'), null);
    assert.equal(count.querySelector('strong').textContent, '1');
    assert.equal(body.querySelector('.loading-row'), null);
    assert.equal(body.querySelectorAll('tr').length, 1);
});
