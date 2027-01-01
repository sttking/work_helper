// Purpose: invariant — the workflow detail leads only within the app: the parent turn, the sub-runs it spawned and the Support
// Calls on it open their own detail at `/admin/trace/workflows/{id}`, the report it made shows by its title (the report screen is
// not in the app), and the tables the person received jump to the SQL attempt that produced them inside this screen. Sub-runs read
// with GetWorkflowTrace's timeline view stand folded under the node the reading names; one that cannot be read is left out and the detail stays.
// The summary line shows elapsed, LLM·SQL totals and tokens, its detail opens in place.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { openDetail, wire, node, gen, attempts, tokens } from './trace-detail-page.mjs';

const parent = wire({
    inputQuestion: '지역별 매출', workflowType: 'CHAT',
    nodes: [node('n-a', 'classifyIntent', 0, 1000, [gen('g-a', 0, 900, { tokenUsage: tokens(100, 10) })]),
        node('n-b', 'askData', 1000, 9000, [gen('g-b', 1000, 2000, { tokenUsage: tokens(50, 5), model: 'm2' })])],
    profile: JSON.stringify({ wall_clock_ms: 10000, llm: { calls: 2, total_time_ms: 1900, avg_time_ms: 950 },
        sql_exec: { calls: 1, total_time_ms: 300, avg_time_ms: 300 }, app_ms_counted_once: true, app_ms: 120,
        app_breakdown: [{ name: 'promptBuild', calls: 2, total_time_ms: 80, avg_time_ms: 40 }, { name: 'newStage', calls: 1, total_time_ms: 5, avg_time_ms: 5 }] }),
    sqlAttempts: attempts({ sql: 'SELECT region FROM sales', execTimeMs: 300, rowCount: 2, endedAt: 8000 },
        { sql: 'SELECT 1', execTimeMs: 10, rowCount: 1, endedAt: 8500 }),
    reading: { discardedCallIds: [], attempts: [{ index: 1, nodeId: 'n-b', receivedItem: 1 }, { index: 2, nodeId: 'n-b', receivedItem: null }],
        failedAt: null, subRunOwners: { 'wf-child': 'n-b', 'wf-gone': 'n-b' }, answerItem: 1 },
    parent: { workflowId: 'wf-up' },
    children: [{ workflowId: 'wf-child', inputQuestion: '서울 매출?', workflowStatus: 'completed' },
        { workflowId: 'wf-gone', inputQuestion: null, workflowStatus: 'error' }],
    supportOf: { workflowId: 'wf-subject', relation: 'ABOUT' },
    supportCalls: [{ workflowId: 'wf-about', relation: 'ABOUT', nodeName: 'labelReview', workflowStatus: 'completed', workflowStart: '2026-01-01T10:00:12' }]
}, 10000);
const child = wire({ workflowId: 'wf-child', inputQuestion: '서울 매출?', workflowStart: '2026-01-01T10:00:02', workflowEnd: '2026-01-01T10:00:08',
    nodes: [node('c-1', 'sqlAgent', 2000, 7000)] });

const { root } = await openDetail({
    workflow: args => (args.workflowId === 'wf-1' ? parent : args.workflowId === 'wf-child' ? child : host.toolError('gone')),
    result: { finalAnswer: '서울 **120**', sqls: [
        { index: 1, sql: 'SELECT region FROM sales', documentIndex: false, loadName: null, error: null, rowCount: 2,
            columns: [{ name: 'region', label: '지역' }], rows: [['서울'], [null]] },
        { index: 9, sql: 'SELECT x FROM doc', documentIndex: true, loadName: null, error: null, rowCount: 0, columns: [], rows: [] }] },
    report: { reportId: 5, title: '월간 매출 보고서', createdAt: '2026-01-01T10:00:00', updatedAt: '2026-01-02T09:00:00', madeHere: false,
        changedSinceSaved: true }
});

test('부모·대상 turn·하위·Support Call 은 앱 안의 그 발화 상세로 간다', () => {
    const hrefs = root.querySelectorAll('.hd-spawn a').map(a => [a.getAttribute('class'), a.getAttribute('href')]);
    assert.deepEqual(hrefs, [
        ['hd-spawn__parent', '/admin/trace/workflows/wf-up'],
        ['hd-spawn__parent', '/admin/trace/workflows/wf-subject'],
        ['hd-spawn__child', '/admin/trace/workflows/wf-about'],
        ['hd-spawn__child', '/admin/trace/workflows/wf-child'],
        ['hd-spawn__child', '/admin/trace/workflows/wf-gone']]);
    assert.match(root.querySelector('.hd-spawn').textContent, /이 turn 을 살핀 Support Call\s*1/);
    assert.equal(root.querySelectorAll('a[href^="/report"]').length, 0);
});

test('보고서는 제목과 그 뒤 고쳐짐·다루기만 함으로 서고 링크는 없다(보고서 화면은 앱 밖)', () => {
    const row = root.querySelectorAll('.hd-answer__row').find(r => r.querySelector('.hd-answer__label').textContent === 'R');
    assert.ok(row);
    assert.equal(row.querySelector('a'), null);
    assert.match(row.textContent, /월간 매출 보고서/);
    assert.equal(row.querySelectorAll('.hd-answer__hint').length, 2);
});

test('받은 표는 답의 표·중간 조회 이름과 행 수로 서고 누르면 그 시도를 품은 node 의 SQL 탭을 연다 — 못 붙은 결과는 따로 선다', async () => {
    const buttons = root.querySelectorAll('.hd-answer [data-trace-jump]');
    assert.deepEqual(buttons.map(b => b.textContent), ['답의 표 · SQL #1 · 2행']);
    await buttons[0].click();
    assert.ok(root.querySelector('[data-row="n1"]').classList.contains('hd-wf__row--selected'));
    const pane = root.querySelector('[data-pane="n1"]');
    assert.ok(!pane.querySelector('[data-dt-section="sql"]').hidden);
    assert.match(pane.querySelector('.hd-dt__title').textContent, /사용자가 받은 표/);
    const loose = root.querySelector('.hd-answer__loose');
    assert.match(loose.textContent, /Document Index/);
    assert.match(loose.querySelector('pre.hd-sql-block').textContent, /SELECT x FROM doc/);
    assert.match(loose.textContent, /행이 없습니다/);
    const cells = pane.querySelectorAll('.result-preview__table td');
    assert.deepEqual(cells.map(c => [c.textContent, c.getAttribute('class')]), [['서울', null], ['NULL', 'hd-null']]);
    assert.equal(pane.querySelector('.result-preview__table th').getAttribute('title'), 'region');
});

test('하위 발화는 판독이 짚은 node 아래 접혀 서고 펼침 단추가 연다 — 못 읽은 하위는 얹지 않는다', async () => {
    assert.deepEqual(host.calls.filter(c => c.name === 'GetWorkflowTrace' && c.arguments.view === 'timeline').map(c => c.arguments.workflowId).sort(), ['wf-1', 'wf-child', 'wf-gone']);
    const subs = root.querySelectorAll('.hd-wf__sub');
    assert.equal(subs.length, 1);
    assert.equal(subs[0].getAttribute('data-sub-of'), 'n1');
    assert.ok(subs[0].hidden);
    assert.equal(subs[0].querySelector('a').getAttribute('href'), '/admin/trace/workflows/wf-child');
    const toggle = root.querySelector('[data-sub-for="n1"]');
    await toggle.click();
    assert.ok(!subs[0].hidden);
    assert.equal(toggle.getAttribute('aria-expanded'), 'true');
    // 하위의 막대는 부모 턴의 축 위에 선다(2~7초 / 10초).
    assert.equal(subs[0].querySelector('.hd-wf__bar').getAttribute('style'), 'left:20.000%;width:50.000%');
});

test('요약 줄은 경과·LLM·SQL·앱 내부·토큰·모델을 말하고, [상세] 가 구간 표를 그 자리에서 연다', async () => {
    const line = root.querySelector('.hd-profile');
    assert.equal(line.querySelector('.hd-profile__total').textContent, '10.0초');
    assert.match(line.textContent, /LLM\s*1\.9초 \(2회, 평균 950ms\)/);
    assert.match(line.textContent, /SQL\s*300ms \(1회, 평균 300ms\)/);
    assert.match(line.textContent, /120ms/);
    assert.match(line.textContent, /150 \/ 15/);
    assert.match(line.textContent, /m, m2/);
    const detail = root.querySelector('.hd-detail');
    assert.ok(detail.classList.contains('hidden'));
    await line.querySelector('.accordion-panel-toggle').click();
    assert.ok(!detail.classList.contains('hidden'));
    assert.deepEqual(detail.querySelectorAll('tbody tr').map(tr => tr.querySelector('td').textContent), ['프롬프트 조립', 'newStage']);
});
