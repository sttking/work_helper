// Purpose: invariant — Branch 의 변경이나 Element 참조를 읽지 못한 것은 "닿는 Eval Case 가 없다" 가 아니다. 읽지 못한 동안 화면은
// 건수를 0 으로 세거나 바꾼 것이 없다고 말하지 않고 읽지 못했다고 말하며, 다음 갱신이 다시 묻는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { serveEval } from './eval-page.mjs';
import { casesPage, classification, evalCase, settle } from './eval-cases-page.mjs';

let reach = () => host.toolError('Service unavailable');
const { doc, alerts } = await casesPage({
    address: '/admin/eval/cases?changed=1',
    tests: [evalCase(11, 1), evalCase(12, 2), evalCase(13, 3)],
    classify: classification('HETEROGENEOUS', { orders: [11, 13], users: [12] }),
    version: { branches: [{ versionId: 205, branchName: 'fix-sales', status: 'ACTIVE' }], pinned: 205 }, versionId: 205,
    beforeOpen: () => serveEval({ reach: args => reach(args) })
});
// 화면 module 은 전역(window·I18n)을 세운 뒤에 싣는다.
const { EvalCaseNav: nav } = await import('../admin/eval/eval-case-nav.js');
const { EvalFilters } = await import('../admin/eval/eval-filters.js');
const menu = () => doc.getElementById('evalNavList').textContent;
const status = () => doc.getElementById('evalNavStatus').textContent;
const total = () => doc.querySelector('#evalFilterStatusGroup [data-status="all"] .segmented__count').textContent;

test('Branch 의 변경을 읽지 못하면 바꾼 것이 없다고 하지 않고, 다음 갱신이 다시 묻는다', async () => {
    assert.ok(alerts.some(([m, type]) => m === 'eval_explorer.nav.diffFailed Service unavailable' && type === 'failure'));
    assert.match(status(), /nav\.changedUnavailable/);
    assert.doesNotMatch(status(), /nav\.changedNone/);
    assert.match(menu(), /nav\.changedUnavailable/);
    assert.doesNotMatch(menu(), /nav\.empty/);
    assert.match(menu(), /nav\.all –/, '모르는 건수는 0 이 아니라 기다림이다');
    assert.equal(total(), '–');
    assert.deepEqual(nav.shownIds(), []);

    reach = () => ({ matchedOn: ['orders'], evalCaseIds: [11] });
    await nav.refresh();
    assert.match(status(), /nav\.changedTables orders/);
    assert.doesNotMatch(status() + menu(), /Unavailable/);
    assert.equal(total(), '1');
    assert.deepEqual(nav.shownIds(), [11]);
});

test('Element 참조를 읽지 못하면 앞 Element 의 답으로 좁히지 않고, 다음 갱신이 다시 묻는다', async () => {
    reach = () => ({ matchedOn: [], evalCaseIds: [12] });
    EvalFilters.setAddress({ changed: false, table: 'users', column: 'id' });
    await settle();
    assert.deepEqual(nav.shownIds(), [12]);

    reach = () => host.toolError('Service unavailable');
    EvalFilters.setAddress({ table: 'orders', column: 'amount' });
    await settle();
    assert.match(status(), /nav\.elementUnavailable/);
    assert.match(menu(), /nav\.elementUnavailable/);
    assert.equal(total(), '–');
    assert.deepEqual(nav.shownIds(), []);

    reach = () => ({ matchedOn: [], evalCaseIds: [11, 13] });
    await nav.refresh();
    assert.equal(status(), '');
    assert.equal(total(), '2');
    assert.deepEqual(nav.shownIds(), [11, 13]);
});
