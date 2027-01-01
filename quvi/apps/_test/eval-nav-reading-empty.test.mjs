// Purpose: incident — web_quvi eval-nav-reading-empty 이식. 2026-12 (UX-1209-27): Eval Case 목록을 열자마자 건수 칩은 '–' 인데
// 탭 머리는 0, 본문은 'Eval Case 가 없습니다' 라고 서로 다르게 말했다. 색인을 받는 동안 빈 목록은 「읽는 중」 줄과 탭 머리 '–' 로 서고,
// 색인이 오면 제 말로 돌아온다. 2026-12-10 (#9860): 연 Eval Case 를 지우고 목록으로 돌아오면 탭 머리가 지운 것을 센 '1' 로 남았고,
// 빈 목록의 첫 그림이 '없습니다' 를 먼저 세웠다.
// 앱에서는 web_quvi 서버가 그린 목록 조각 자리에 화면이 그린 조각이 서고, 색인(web_quvi `/case-index`)은 목록과 같은 도구
// (ReadEval cases)다 — 같은 인자면 한 번에 오므로, 이 시험은 분류 축 없이(`by=none`, 목록만 싣는 낱값) 둘을 갈라 색인만 붙잡는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, reopen, evalCase, settle } from './eval-cases-page.mjs';

const ADDRESS = '/admin/eval/cases?q=x&by=none';
let rows = [];
let release = null;
const lists = (tests) => [{ universeId: 1, versionId: 100, writable: true, tests }];
const { doc, EvalCases } = await casesPage({
    address: ADDRESS,
    // 색인은 `by` 를 싣지 않는다 — 그 읽기만 release() 를 기다린다.
    tests: args => (args.by == null ? new Promise(r => { release = () => r(lists(rows)); }) : rows)
});
// 화면 module 은 전역(window·I18n)을 세운 뒤에 싣는다.
const { EvalCaseNav: nav } = await import('../admin/eval/eval-case-nav.js');
const container = () => doc.getElementById('evalListContainer');
const empty = () => container().querySelector('.data-grid__empty:not([data-list-reading])');
const reading = () => container().querySelector('[data-list-reading]');
const tabCount = () => doc.getElementById('evalCasesCount').textContent;

test('색인을 받는 동안 빈 목록은 없다는 말 대신 읽는 중 줄과 탭 머리 – 로 서고, 색인이 오면 없다는 말로 돌아온다', async () => {
    assert.ok(empty(), '목록은 왔다');
    assert.equal(empty().hidden, true, '읽는 동안에는 "없습니다" 를 말하지 않는다');
    assert.ok(reading(), '읽는 중 줄이 선다');
    assert.equal(container().querySelectorAll('[data-list-reading]').length, 1, '읽는 중 줄은 하나다');
    assert.equal(tabCount(), '–', '건수 칩과 같이 모름을 말한다');
    release();
    await settle();
    assert.equal(empty().hidden, false, '색인이 오면 빈 목록은 제 말로 돌아온다');
    assert.equal(reading(), null);
    assert.equal(tabCount(), '0');
});

test('행이 있는 목록의 탭 머리 건수는 서버가 센 것이라 색인을 읽는 동안에도 그대로다', async () => {
    rows = [1, 2, 3, 4, 5].map(n => evalCase(10 + n, n));
    // 목록이 없으면 목록으로 돌아오는 길이 목록을 다시 받는다.
    container().innerHTML = '';
    EvalCases.showList(false);
    await settle();
    assert.equal(container().querySelectorAll('.data-grid__row').length, 5);
    release = null;
    const pending = nav.reload();
    await settle();
    assert.ok(release, '색인을 다시 받는 중이다');
    assert.equal(tabCount(), '5');
    assert.equal(reading(), null);
    release();
    await pending;
    assert.equal(tabCount(), '5');
});

test('연 Eval Case 를 지우고 목록으로 돌아와 목록을 받는 동안 탭 머리는 앞서 센 수가 아니라 – 다', async () => {
    container().innerHTML = '';
    doc.getElementById('evalCasesCount').textContent = '1';
    rows = [];
    const pending = nav.reload();
    await settle();
    assert.equal(tabCount(), '–', '색인을 받는 동안');
    release();
    await pending;
    assert.equal(tabCount(), '–', '색인이 와도 목록을 아직 못 받았으면 건수를 모른다');
    EvalCases.showList(false);
    await settle();
    assert.equal(tabCount(), '0', '목록이 오면 서버가 센 수');
});

// 화면이 다시 서는 것은 새로 연 페이지다(EvalCases.open) — web_quvi 의 첫 그림처럼 이번에 받을 색인을 기다린다.
test('다시 선 화면의 빈 목록 첫 그림은 없다는 말 대신 읽는 중 줄이고, 색인이 오면 없다는 말로 돌아온다', async () => {
    rows = [];
    release = null;
    const opened = reopen(EvalCases, ADDRESS);
    await settle();
    assert.ok(release, '다시 선 화면은 색인을 다시 받는다');
    assert.equal(empty().hidden, true, '첫 그림에 "없습니다" 가 서지 않는다');
    assert.equal(container().querySelectorAll('[data-list-reading]').length, 1, '읽는 중 줄은 하나다');
    release();
    await opened;
    assert.equal(empty().hidden, false);
    assert.equal(reading(), null);
});
