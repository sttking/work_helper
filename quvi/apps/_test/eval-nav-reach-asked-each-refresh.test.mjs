// Purpose: invariant — Eval Case 가 딛는 Semantic Layer 참조는 부르는 그때 계산한 것만 쓴다. Branch 의 변경이 닿는 Eval Case 와
// Element 를 딛는 Eval Case 는 갱신마다 다시 물어, 앞서 받은 답으로 회귀 범위를 좁히지 않는다.
// Rule: TI-I13
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { serveEval } from './eval-page.mjs';
import { casesPage, classification, evalCase, settle } from './eval-cases-page.mjs';

let reach = () => ({ matchedOn: ['orders'], evalCaseIds: [11] });
const { doc } = await casesPage({
    address: '/admin/eval/cases?changed=1',
    tests: [evalCase(11, 1), evalCase(12, 2), evalCase(13, 3)],
    classify: classification('HETEROGENEOUS', { orders: [11, 13], users: [12] }),
    version: { branches: [{ versionId: 205, branchName: 'fix-sales', status: 'ACTIVE' }], pinned: 205 }, versionId: 205,
    beforeOpen: () => serveEval({ reach: args => reach(args) })
});
// 화면 module 은 전역(window·I18n)을 세운 뒤에 싣는다.
const { EvalCaseNav: nav } = await import('../admin/eval/eval-case-nav.js');
const { EvalFilters } = await import('../admin/eval/eval-filters.js');
const menu = () => doc.getElementById('evalNavList');
const status = () => doc.getElementById('evalNavStatus').textContent;
const comeBack = async () => { doc.dispatchEvent({ type: 'visibilitychange' }); await settle(); };

test('다른 탭에서 같은 Branch 의 테이블을 더 고치고 돌아오면 그 변경이 닿는 묶음도 선다', async () => {
    assert.deepEqual(nav.shownIds(), [11]);
    assert.doesNotMatch(menu().innerHTML, /data-group-key="users"/);

    reach = () => ({ matchedOn: ['orders', 'users'], evalCaseIds: [11, 12] });
    await comeBack();
    assert.deepEqual(nav.shownIds(), [11, 12]);
    assert.match(menu().innerHTML, /data-group-key="users"/);
    assert.match(status(), /nav\.changedTables orders, users/);
});

test('갱신이 겹치면 늦게 온 앞 물음의 답이 나중 답을 덮지 않는다', async () => {
    let release;
    const gate = new Promise(r => { release = r; });
    reach = async () => { await gate; return { matchedOn: ['orders'], evalCaseIds: [11] }; };
    const first = nav.refresh();
    await settle();
    assert.deepEqual(nav.shownIds(), [11, 12], '받는 동안은 앞 답으로 그려 둔다');
    reach = () => ({ matchedOn: ['orders', 'users'], evalCaseIds: [11, 12, 13] });
    await nav.refresh();
    release();
    await first;
    assert.deepEqual(nav.shownIds(), [11, 12, 13]);
});

test('다시 묻다 읽지 못하면 앞 답을 지금 범위로 보이지 않는다', async () => {
    reach = () => host.toolError('Service unavailable');
    await nav.refresh();
    assert.match(status(), /nav\.changedUnavailable/);
    assert.deepEqual(nav.shownIds(), []);
});

test('같은 Element 로 좁힌 채 돌아와도 그 Element 를 딛는 Eval Case 를 다시 묻는다', async () => {
    reach = () => ({ matchedOn: [], evalCaseIds: [12] });
    EvalFilters.setAddress({ changed: false, table: 'users', column: 'id' });
    await settle();
    assert.deepEqual(nav.shownIds(), [12]);

    reach = () => ({ matchedOn: [], evalCaseIds: [12, 13] });
    await comeBack();
    assert.deepEqual(nav.shownIds(), [12, 13]);

    reach = () => host.toolError('Service unavailable');
    await comeBack();
    assert.match(status(), /nav\.elementUnavailable/);
    assert.deepEqual(nav.shownIds(), []);
});
