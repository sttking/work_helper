// Purpose: incident — web_quvi trace-list-phone-fold, moved with the screen. 2026-11 at phone width (390px) Trace's Workflow and
// Session tables were two or three screens wide, so the status and signal cells that say a turn just failed sat two swipes
// away (#7272); then the unsized user cell halved the question cell and the start·elapsed cell cut the elapsed time (#7747),
// and the last header overflowed its cell (#7982). 2026-12 folding at phone width left the question two letters wide at 800–1024
// with the rail standing (#10100); the table folds below 1100px. 2026-12 the not-run signal's Node name shrank to nothing in a
// narrow cell; at narrow widths the badge wraps so the name shows whole.
// Here the tables are the ones the screen draws from the list tools, the rules the app's trace.css.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { tracePage, tracePageOf } from './trace-page.mjs';

const css = fs.readFileSync(new URL('../admin/css/pages/trace.css', import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

const workflow = { workflowId: 'wf-1', workflowType: 'CHAT', userId: 'user1', workflowStart: '2026-12-01T10:00:00',
    workflowEnd: '2026-12-01T10:00:03', workflowStatus: 'completed', inputQuestion: 'q', signals: ['not_run:LABEL'],
    children: [{ workflowId: 'wf-2', workflowType: 'NL2SQL', userId: 'user1', workflowStart: '2026-12-01T10:00:01',
        workflowEnd: '2026-12-01T10:00:02', workflowStatus: 'completed', inputQuestion: 'sub', signals: [] }] };
const session = { sessionId: 's-1', userId: 'user1', universeName: 'Acme', sessionStart: '2026-12-01T10:00:00',
    sessionEnd: '2026-12-01T11:00:00', sessionQuestion: 'q', sessionStatus: 'closed' };
traceTools.workflows(() => tracePageOf([workflow]));
traceTools.sessions(() => tracePageOf([session]));
traceTools.summary(() => ({ since: '10m', from: '2026-12-01T10:00:00', turns: 0, errors: 0, signals: 0 }));

const doc = await tracePage('/admin/trace?view=workflow');
const { TraceList } = await import('../admin/trace/trace-list.js');
const { frameHistory } = await import('../admin/core/frame-history.js');

const cls = el => el.getAttribute('class') || '';

test('Workflow 표는 사용자 ID·종류 칸을 접고, 그 값을 질문 칸 안의 작은 줄에도 싣는다', async () => {
    await TraceList.open();
    const heads = doc.querySelectorAll('table.trace-table--workflow thead th');
    assert.equal(heads.length, 6);
    // 접는 머리: 사용자 ID·종류. 시작·소요 시간은 한 칸으로 합쳐 접지 않는다.
    assert.deepEqual(heads.filter(th => cls(th).includes('trace-fold')).map(th => th.getAttribute('data-sort')), ['user', 'type']);
    const rows = doc.querySelectorAll('table.trace-table--workflow tbody tr');
    assert.equal(rows.length, 2, '부모와 그 밑의 하위 발화');
    for (const row of rows) {
        const cells = row.children;
        // 접는 칸: 사용자 ID·종류. 상태·신호·시작 칸은 접지 않는다 — 질문 칸 말고 폭 없는 칸이 남으면 질문과 폭을 반씩 나눈다.
        assert.equal(cells.filter(td => cls(td) === 'row-link-cell trace-fold').length, 2);
        assert.equal(cells.filter(td => cls(td) === 'row-link-cell').length, 3); // 상태 · 신호 · 시작·소요 시간
        assert.equal(row.querySelectorAll('a.row-link.trace-signals').length, 1);
        const meta = row.querySelector('.trace-row-meta');
        assert.equal(meta.children.length, 2);
        // 질문은 작은 줄과 따로 감싼다 — 두 줄 자르기를 앵커에 걸면 작은 줄까지 같이 잘린다.
        const question = row.querySelector('.trace-row-question');
        assert.equal(question.parentNode, meta.parentNode);
        assert.equal(question.contains(meta), false);
    }
});

test('Session 표는 Universe·시작·종료·소요 시간 칸을 접고 질문 칸의 작은 줄에 싣는다', async () => {
    frameHistory.pushState(null, '', '/admin/trace?view=session');
    await TraceList.open();
    const heads = doc.querySelectorAll('table.trace-table--session thead th');
    assert.equal(heads.length, 7);
    assert.deepEqual(heads.filter(th => cls(th).includes('trace-fold')).map(th => th.getAttribute('data-sort') || th.textContent),
        ['Universe', 'time', 'ended', '소요 시간']);
    const row = doc.querySelector('table.trace-table--session tbody tr');
    assert.equal(row.children.filter(td => cls(td) === 'row-link-cell trace-fold').length, 4);
    assert.equal(row.querySelectorAll('.trace-row-meta').length, 1);
    assert.equal(row.querySelectorAll('.trace-row-meta > .trace-row-meta__end').length, 1);
});

test('접는 칸과 작은 줄은 1100px 아래에서만 바뀌고, 폭 밖으로 밀지 않게 표가 고정 배치다', () => {
    const at = css.indexOf('@media (max-width: 1099px)', css.indexOf('.trace-row-meta'));
    assert.notEqual(at, -1);
    const phone = css.slice(at);
    assert.match(css, /^\.trace-row-meta \{\s*display: none;/m);
    assert.match(phone, /\.trace-table \{\s*table-layout: fixed;/);
    assert.match(phone, /\.trace-table \.trace-fold \{\s*display: none;/);
    assert.match(phone, /\.trace-row-meta \{\s*display: block;/);
    // Workflow 의 시작·소요 칸은 한 줄로 자르지 않고 소요 시간을 아랫줄로 내린다.
    assert.match(phone, /\.trace-table--workflow td\.row-link-cell:last-child > \.row-link \{\s*white-space: normal;/);
    assert.match(phone, /\.trace-table--workflow td:last-child \.trace-list__mute \{\s*display: block;/);
    // Workflow 의 질문은 두 줄까지 보이고, 맨 끝 머리는 정렬 손잡이까지 줄을 넘겨 칸 밖으로 넘치지 않는다.
    assert.match(phone, /\.trace-table--workflow \.trace-row-question \{[^}]*-webkit-line-clamp: 2;[^}]*white-space: normal;/);
    assert.match(phone, /\.trace-table--workflow th:last-child,\s*\.trace-table--workflow th:last-child > \.admin-table__sort \{\s*white-space: normal;/);
    // 신호 배지는 줄을 바꾸고, 줄어드는 Node 이름(__clip)은 줄바꿈으로 다 보인다 — 줄어들기만 하면 0 폭이 되어 사라진다.
    assert.match(phone, /\.trace-table \.trace-signals > \.status-badge \{[^}]*flex-wrap: wrap;/);
    assert.match(phone, /\.trace-signals > \.status-badge > \.status-badge__clip \{[^}]*overflow: visible;[^}]*white-space: normal;/);
    // 접는 규칙이 media 밖에 새면 노트북 폭에서도 칸이 사라진다.
    assert.equal(css.replace(/@media[^{]*\{[\s\S]*?\n\}/g, '').includes('.trace-fold'), false);
});
