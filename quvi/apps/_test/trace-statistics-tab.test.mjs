// Purpose: boundary — Trace 의 Statistics 탭이 web_quvi 가 `/analysis-evidence/overview` 로 읽던 집계를 operator tool ListWorkflows 의
// statistics 보기로 읽는다: 주소의 조건이 그 도구의 인자(startFrom·startTo 는 센 날짜, userId·channel·type·excludeStarter)로 가고,
// Universe 는 싣지 않으며, 몸이 길어 조각으로 와도 한 덩어리로 읽어 같은 숫자·표·링크를 그린다. 조건 줄의 질의 유형 칸과 사용자
// datalist 는 이 탭이 채우고, 안쪽 탭은 주소의 statsTab 에 살며, 못 읽으면 기다림이 아니라 못 읽었다고 말한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { tracePage, lastCall, alerts } from './trace-page.mjs';

const BODY = {
    asked: 12, asked_answered: 9, asked_errors: 1, answers: 10, answer_accounts: 3, groups: 2, top10_answers: 10,
    table_candidates: 40, table_selected: 4, truncated: false,
    questions: [
        { key: 'g1', question: '지점별 신규 고객', similar: ['지점별 고객'], variants: 3, answers: 7, accounts: 2, type: 'GROUPED',
          tables: ['customers'], starter: true, gold: true, latest_workflow_id: 'wf-7' },
        { key: 'q:abc', question: '잔액', similar: [], variants: 1, answers: 3, accounts: 1, type: 'SINGLE_VALUE', tables: [],
          starter: false, gold: false, latest_workflow_id: 'wf-3' }
    ],
    types: [{ type: 'GROUPED', answers: 7, tables: ['customers'] }, { type: 'UNRECORDED', answers: 3, tables: [] }],
    tables: [{ name: 'customers', candidates: 30, looked_up: 5, selected: 3, used: 3, accounts: 2, last_used: '2026-10-29T10:15:00' }],
    accounts: [{ user_id: 'user1', asked: 8, answered: 6, errors: 1 }, { user_id: 'user2', asked: 4, answered: 3, errors: 0 }]
};

// 몸이 길면 도구가 글 조각으로 자른다 — 이 시험은 늘 두 조각으로 준다.
const text = JSON.stringify(BODY);
const half = Math.floor(text.length / 2);
let failing = false;
host.tools.ListWorkflows = (args) => {
    if (args.view === 'summary') return { success: true, data: { view: 'summary', body: { since: '10m', from: '2026-10-29T10:00:00', turns: 0, errors: 0, signals: 0 } } };
    if (failing) return host.toolError('statistics: refused');
    const offset = args.offset || 0;
    return offset === 0
        ? { success: true, data: { view: 'statistics', totalChars: text.length, offset: 0, nextOffset: half, bodyText: text.slice(0, half) } }
        : { success: true, data: { view: 'statistics', totalChars: text.length, offset, nextOffset: null, bodyText: text.slice(offset) } };
};

const doc = await tracePage('/admin/trace?view=stats&startFrom=2026-10-01T09:30&startTo=2026-10-03T08:00&userId=user1&universeId=3'
    + '&queryType=GROUPED&excludeStarter=true&statsTab=types&status=error', { roles: ['AUDITOR'] });
globalThis.InfoTip = { html: t => `<span class="info-tip"><span class="info-tip__pop">${t}</span></span>` };
await import('../admin/shared/loading.js');
await import('../admin/shared/clip.js');
const { TraceList } = await import('../admin/trace/trace-list.js');
const { frameLocation, frameHistory } = await import('../admin/core/frame-history.js');
await TraceList.open();
await host.settle();

const param = (href, name) => new URL(href, 'http://app').searchParams.get(name);

test('주소의 조건이 statistics 보기의 인자로 간다 — 기간은 센 날짜, Universe·상태는 싣지 않고, 조각은 offset 으로 이어 읽는다', () => {
    const calls = host.calls.filter(c => c.name === 'ListWorkflows' && c.arguments.view === 'statistics').map(c => c.arguments);
    assert.deepEqual(calls[0], { view: 'statistics', startFrom: '2026-10-01', startTo: '2026-10-03', userId: 'user1',
        channel: 'QUESTIONS', type: 'GROUPED', excludeStarter: true });
    assert.deepEqual(calls[1], Object.assign({}, calls[0], { offset: half }));
    assert.equal(calls.length, 2);
});

test('숫자 띠와 세 표를 몸 그대로 그리고, 주소의 안쪽 탭이 켜져 있다', () => {
    assert.equal(doc.getElementById('aoKpiAsked').textContent, '12');
    assert.equal(doc.getElementById('aoKpiAnswers').textContent, '10');
    assert.equal(doc.getElementById('aoKpiSelection').textContent, '10%');
    assert.equal(doc.querySelector('#aoInnerTabs .tabs__tab--active').dataset.tab, 'types');
    assert.equal(doc.querySelector('[data-pane="types"]').hidden, false);
    assert.equal(doc.querySelector('[data-pane="questions"]').hidden, true);
    assert.equal(doc.getElementById('aoQuestions').querySelectorAll('tr').length, 2);
    // UNRECORDED 는 [Table 보기] 가 없다.
    assert.equal(doc.getElementById('aoTypes').querySelectorAll('[data-type]').length, 1);
    assert.equal(doc.getElementById('aoModels').querySelectorAll('tr').length, 1);
    assert.equal(doc.getElementById('aoEmpty').hidden, true);
    assert.ok(doc.getElementById('aoNote').querySelector('.info-tip'));
});

test('조건 줄의 질의 유형 칸과 사용자 datalist 는 이 탭이 채운다 — 유형은 거를 수 있는 여섯, 고른 값이 서 있다', () => {
    const select = doc.getElementById('traceQueryType');
    assert.deepEqual(select.querySelectorAll('option').map(o => o.getAttribute('value')),
        ['', 'SINGLE_VALUE', 'GROUPED', 'TOP_N', 'LIST', 'COMPOUND', 'UNKNOWN']);
    assert.equal(select.value, 'GROUPED');
    assert.deepEqual(doc.getElementById('traceUserList').querySelectorAll('option').map(o => o.getAttribute('value')), ['user1', 'user2']);
});

test('숫자의 링크는 앱 안의 Workflow 목록·발화 상세·분석 근거로 가고, 센 조건만 싣는다', () => {
    const asked = doc.getElementById('aoKpiAskedLink').getAttribute('href');
    assert.equal(param(asked, 'view'), 'workflow');
    assert.equal(param(asked, 'startFrom'), '2026-10-01T00:00');
    assert.equal(param(asked, 'startTo'), '2026-10-03T23:59');
    assert.equal(param(asked, 'exactUser'), 'true');
    assert.equal(param(asked, 'channel'), 'QUESTIONS');
    assert.equal(param(asked, 'status'), null, '이 화면이 세지 않는 목록 조건');

    const rows = doc.getElementById('aoQuestions').querySelectorAll('tr');
    const group = rows[0].querySelector('.admin-table__num a').getAttribute('href');
    assert.equal(param(group, 'group'), 'g1');
    const sentence = rows[1].querySelector('.admin-table__num a').getAttribute('href');
    assert.equal(param(sentence, 'question'), '잔액');
    assert.equal(rows[0].querySelector('.admin-table__actions a').getAttribute('href'), '/admin/trace/workflows/wf-7');

    const records = doc.getElementById('aoModels').querySelector('.admin-table__actions a').getAttribute('href');
    assert.ok(records.startsWith('/admin/analysis-evidence?'), records);
    assert.equal(param(records, 'table'), 'customers');
    assert.equal(param(records, 'from'), '2026-10-01');
    assert.equal(param(records, 'to'), '2026-10-03');
    assert.equal(param(records, 'userId'), 'user1');
    assert.equal(param(records, 'exactUser'), 'true');
    for (const a of doc.querySelectorAll('#traceStatistics a[href]')) {
        const href = a.getAttribute('href');
        assert.ok(href === '#' || href.startsWith('/admin/'), href);
    }
});

test('안쪽 탭과 숫자 칸은 주소의 statsTab 만 바꾸고 다시 읽지 않는다', async () => {
    const before = host.calls.length;
    await doc.querySelector('#aoInnerTabs [data-tab="tables"]').click();
    assert.equal(new URLSearchParams(frameLocation.search).get('statsTab'), 'tables');
    assert.equal(doc.querySelector('[data-pane="tables"]').hidden, false);
    assert.equal(doc.getElementById('aoNote').textContent, I18n.t('analysis_evidence.overview.note.models'));
    await doc.querySelector('[data-goto="questions"]').click();
    assert.equal(new URLSearchParams(frameLocation.search).has('statsTab'), false);
    assert.equal(new URLSearchParams(frameLocation.search).get('userId'), 'user1');
    assert.equal(host.calls.length, before);
});

test('[Table 보기] 는 그 유형으로 거른 Table 표를 새 주소로 연다', async () => {
    await doc.getElementById('aoTypes').querySelector('[data-type]').click();
    await host.settle();
    const q = new URLSearchParams(frameLocation.search);
    assert.equal(q.get('queryType'), 'GROUPED');
    assert.equal(q.get('statsTab'), 'tables');
    assert.equal(lastCall('ListWorkflows', 'statistics').type, 'GROUPED');
    assert.equal(doc.querySelector('#aoInnerTabs .tabs__tab--active').dataset.tab, 'tables');
});

test('못 읽으면 토스트와 함께 「불러오지 못했습니다」 — 기다림을 남기지 않는다', async () => {
    failing = true;
    alerts.length = 0;
    frameHistory.pushState(null, '', '/admin/trace?view=stats&days=7');
    await TraceList.open();
    await host.settle();
    assert.equal(alerts.length, 1);
    assert.equal(alerts[0][0], 'error');
    assert.equal(doc.getElementById('aoEmpty').textContent, I18n.t('common.loadFailed'));
    failing = false;
});
