// Purpose: invariant — web_quvi eval-nav-groups-without-classification 이식. 고른 묶음은 목록을 그 묶음들의 합집합으로만 좁힌다.
// 분류를 받는 중이거나 받지 못해 묶음을 풀 수 없는 동안 분류 메뉴는 거르지 않은 모집단을 세지 않고, "보이는 것 실행" 도 고른 묶음
// 밖의 Eval Case 를 대상으로 삼지 않는다. 분류가 오면 목록의 각 행이 그 행의 묶음 이름을 단다.
// 앱에서는 분류가 ReadEval classify view 다. [보이는 것 실행] 단추는 앱에 없다(실행은 채팅에서 에이전트가 한다) — 그 대상이던
// shownIds 를 본다. 목록을 묶음으로 좁히는 것은 서버의 일이라 이 시험의 목록 도구는 세 행을 그대로 준다.
// Rule: TI-C2
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { casesPage, evalCase, settle } from './eval-cases-page.mjs';

const CLASSIFIED = {
    axis: 'HETEROGENEOUS', versionId: 100,
    groups: [{ groupKey: 'orders', label: 'orders' }, { groupKey: 'users', label: 'users' }],
    evalCaseIdToGroupKey: { 11: 'orders', 12: 'users', 13: 'orders' },
};
let classify = 'fail';
const { doc, alerts } = await casesPage({
    address: '/admin/eval/cases?group=orders',
    tests: [evalCase(11, 1), evalCase(12, 2), evalCase(13, 3)],
    classify: async () => {
        if (classify === 'fail') return host.toolError('Service unavailable');
        if (typeof classify === 'function') await classify();
        return JSON.parse(JSON.stringify(CLASSIFIED));
    }
});
// 화면 module 은 전역(window·I18n)을 세운 뒤에 싣는다.
const { EvalCaseNav: nav } = await import('../admin/eval/eval-case-nav.js');
const { EvalFilters } = await import('../admin/eval/eval-filters.js');
const navList = () => doc.getElementById('evalNavList');
const slot = id => doc.getElementById('eval-group-slot-' + id);

test('분류를 받지 못하면 고른 묶음이 있는 분류 메뉴는 아무것도 세지 않고 "보이는 것 실행" 의 대상이 없다', async () => {
    await nav.refresh();
    assert.deepEqual(nav.shownIds(), [], '거르지 않은 모집단을 실행 대상으로 삼지 않는다');
    assert.equal(nav.scopeIds().size, 0);
    assert.match(navList().textContent, /eval_explorer\.nav\.classificationUnavailable/);
    assert.doesNotMatch(navList().innerHTML, /data-group-key/, '묶음을 풀 수 없으면 묶음 목록을 그리지 않는다');
    assert.equal(slot(11).textContent, '–', '분류를 아직 모르면 행의 분류 칸은 비어 있지 않고 기다림(–)을 둔다');
    assert.ok(alerts.some(([m, t]) => m === 'eval_main.filter.classificationError Service unavailable' && t === 'failure'));
});

test('분류를 받는 동안에도 분류 메뉴는 좁혀진 채로 기다린다', async () => {
    nav.invalidate();
    let release;
    const gate = new Promise(r => { release = r; });
    classify = () => gate;
    const pending = nav.refresh();
    await settle();
    assert.deepEqual(nav.shownIds(), []);
    assert.match(navList().textContent, /common\.loading/);
    release();
    await pending;
    assert.deepEqual(nav.shownIds(), [11, 13], '분류가 오면 고른 묶음으로 좁혀진다');
    assert.equal(slot(12).textContent, 'users', '분류가 오면 행이 자기 묶음 이름을 단다');
    assert.equal(doc.getElementById('evalListContainer').dataset.grouped, 'true');
});

test('이름이 여럿인 묶음은 칸에 첫 이름 칩과 접힌 개수만 서고 전문은 칸 툴팁에 둔다', async () => {
    const saved = JSON.parse(JSON.stringify(CLASSIFIED));
    CLASSIFIED.groups.push({ groupKey: 'items,orders,users', label: 'items,orders,users' });
    CLASSIFIED.evalCaseIdToGroupKey[12] = 'items,orders,users';
    try {
        nav.invalidate();
        await nav.refresh();
        assert.equal(slot(12).querySelectorAll('.eval__group-pill').length, 1);
        assert.equal(slot(12).querySelector('.eval__group-pill').textContent, 'items');
        assert.equal(slot(12).querySelector('.eval__group-more').textContent, '+2');
        assert.equal(slot(12).title, 'items, orders, users');
        assert.equal(slot(11).querySelector('.eval__group-more'), null, '이름이 하나면 접힌 개수 칩이 없다');
    } finally {
        Object.assign(CLASSIFIED, saved);
    }
});

test('축이 없으면 묶음은 분류를 걸지 않는다', async () => {
    EvalFilters.setAddress({ by: 'none' });
    await settle();
    await nav.refresh();
    assert.equal(nav.scopeIds(), null);
    assert.deepEqual(nav.shownIds(), [11, 12, 13]);
    assert.equal(doc.getElementById('evalListContainer').dataset.grouped, 'false');
});
