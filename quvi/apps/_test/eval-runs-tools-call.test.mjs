// Purpose: boundary — Eval Runs 화면이 web_quvi 의 REST 대신 호스트에 부르는 도구와 그 인자. 목록은 ReadEval view runPage 에 quvi-data
// `/api/eval/runs/page` 의 query 그대로(Universe 는 싣지 않는다 — 도구가 부른 사람의 Universe 를 읽는다), version 고르기는 ReadVersions 의
// main 이력과 모든 Branch. 둘을 고르면 견주는 링크가 선다. 메뉴 줄의 맨 주소(`/admin/eval`)는 집인 Eval Runs 의 주소로 옮겨
// 적는다(옛 주소의 규칙은 eval-legacy-address).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { runsPage, serveVersion, settle } from './eval-page.mjs';

const list = { content: [
    { id: 9, status: 'COMPLETED', totalCount: 3, passCount: 2, triggeredBy: 'user1', branchName: 'main', versionNumber: 3, versionId: 100 },
    { id: 7, status: 'COMPLETED', totalCount: 3, passCount: 1, triggeredBy: 'user1', branchName: 'main', versionNumber: 3, versionId: 100 }
], totalElements: 2, totalPages: 1, triggeredByOptions: ['user1'], sort: 'pass,desc' };
const { doc } = await runsPage({ address: '/admin/eval/runs?version=37&by=user1&sort=pass,desc&page=2', runList: list });
const { frameLocation } = await import('../admin/core/frame-history.js');
const calls = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const evalCalls = view => calls('ReadEval').filter(a => a.view === view);

test('주소의 조건을 ReadEval runPage 의 인자로 그대로 싣는다', () => {
    assert.equal(frameLocation.pathname, '/admin/eval/runs');
    assert.equal(frameLocation.search, '?version=37&by=user1&sort=pass,desc&page=2');
    assert.deepEqual(evalCalls('runPage')[0], { view: 'runPage', page: 1, size: 20, versionId: 37, triggeredBy: 'user1', sort: 'pass,desc' });
});

test('version 고르기는 main 의 commit 과 모든 상태의 Branch 다 — 주소의 version 이 목록에 없으면 번호로 세운다', () => {
    host.calls.length = 0;
    serveVersion({ history: [{ versionId: 100, version: 3 }, { versionId: 90, version: 2 }],
        branches: [{ versionId: 205, branchName: 'fix-sales', status: 'ACTIVE' }, { versionId: 206, branchName: 'old', status: 'MERGED' }] });
    return import('../admin/eval/eval-runs.js').then(async ({ EvalRuns }) => {
        await EvalRuns.open();
        await settle();
        const branchesCall = calls('ReadVersions').find(a => a.view === 'branches');
        assert.deepEqual(branchesCall, { view: 'branches' }, '상태를 걸지 않는다 — 닫히거나 merge 된 Branch 의 run 도 고른다');
        const options = doc.getElementById('evalRunsVersion').querySelectorAll('option').map(o => [o.getAttribute('value'), o.textContent]);
        assert.deepEqual(options, [['', 'eval_run.list.allVersions'], ['205', 'fix-sales'], ['206', 'old'], ['100', 'main v3'],
            ['90', 'main v2'], ['37', '#37']]);
    });
});

test('둘을 고르면 큰 번호의 run 이 작은 번호와 견주는 링크가 선다', async () => {
    const pick = id => { const box = doc.querySelector(`[data-run-pick="${id}"]`); box.checked = true; return doc.dispatch('change', box); };
    await pick(7);
    await pick(9);
    assert.equal(doc.getElementById('evalRunsBulkbar').hidden, false);
    const compare = doc.getElementById('evalRunsCompare');
    assert.equal(compare.hidden, false);
    assert.equal(compare.href, '/admin/eval/runs/9?compare=7');
});
