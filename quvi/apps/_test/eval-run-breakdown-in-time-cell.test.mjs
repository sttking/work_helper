// Purpose: incident — web_quvi eval-run-breakdown-in-time-cell · eval-run-trace-without-workflow 이식. 2026-12 노트북
// 폭(1280)에서 Eval Run 상세 표의 맨 오른쪽 'NL2SQL · SQL 실행 · Tool 호출' 칸이 판 밖으로 밀려 머리가 'NL' 두 글자만 보였다(UX-1203-05).
// 잰 값은 따로 한 칸이 아니라 시간 칸의 둘째 줄이고, 한 행의 시간은 '답' 하나이며 그 부분(SQL 실행·Tool 호출)이 이름을 단 채 아래에 선다.
// Trace 칸: 2026-11(#8591) Gold SQL 이 못 돌아 Agent 를 돌기 전에 끝난 행의 [Trace] 가 눌리는 모양으로 서서, 누르면 기록 없는 「존재하지
// 않는 입력값입니다.」 로 갔다. 돈 Workflow 가 없는 행의 [Trace] 는 흐려 못 누르고 왜 없는지를 툴팁으로 말하며, 있는 행은 앱 안의 그
// 발화 상세로 간다. Trace 가 닫힌 사람에게는 서지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runPage, screenMarkup, RUN_ROOT } from './eval-page.mjs';

const { doc } = await runPage({
    summary: { id: 7, status: 'COMPLETED', totalCount: 2, passCount: 0, failCount: 2, settingsSnapshot: { mode: 'sequential' } },
    cases: { rows: [
        { displayNo: 1, viewEvalCaseId: 1, viewDisplayNo: 1, question: 'q1',
            now: { bucket: 'FAIL', workflowId: 'wf-1', totalTimeMs: 52300, nl2sqlTimeMs: 48210, sqlExecTimeMs: 600, totalToolCalls: 11,
                timePassed: false, timeFailReason: 'nl2sql_time=48210ms > max 30000ms' } },
        { displayNo: 2, viewEvalCaseId: 2, viewDisplayNo: 2, question: 'q2',
            now: { bucket: 'FAIL', workflowId: null, totalTimeMs: 300 } },
        { displayNo: 3, viewEvalCaseId: 3, viewDisplayNo: 3, question: 'q3',
            now: { bucket: 'FAIL', workflowId: 'wf-3', totalTimeMs: 9500, nl2sqlTimeMs: 9000, sqlExecTimeMs: 9000, totalToolCalls: 2,
                timePassed: false, timeFailReason: 'sql_exec_time=9000ms > max 5000ms' } },
    ] }
});

const cellsOf = (i) => doc.getElementById('evalRunBody').querySelectorAll('tr')[i].querySelectorAll('td');
const timeOf = (i) => [...cellsOf(i)].find(td => td.outerHTML.includes('class="admin-table__num"'));

test('행의 칸 수는 표 머리의 칸 수와 같다 — 잰 값만의 칸이 없다', () => {
    const head = /<table class="admin-table eval__run-table">[\s\S]*?<thead>([\s\S]*?)<\/thead>/.exec(screenMarkup(RUN_ROOT));
    assert.ok(head, 'eval__run-table thead');
    const headCount = (head[1].match(/<th[\s>]/g) || []).length;
    assert.equal(cellsOf(0).length, headCount);
    assert.equal(cellsOf(1).length, headCount);
    assert.match(head[1], /eval_run\.page\.col\.answerTime/);
});

test('시간 칸은 답 시간 하나를 이름과 함께 보이고, 그 아래 SQL 실행·Tool 호출을 이름 단 부분으로 둔다 — 넘은 값을 칠한다', () => {
    const time = timeOf(0);
    assert.ok(time, 'time cell');
    assert.equal(time.querySelector('.eval__time-label').textContent, 'eval_run.time.label.answer');
    assert.equal(time.textContent.includes('52.3s'), false, '전체 걸린 시간은 행에 서지 않는다');
    const parts = time.querySelector('.eval__time-parts');
    assert.ok(parts, time.outerHTML);
    assert.match(parts.textContent, /eval_run\.page\.sqlExecTime 0\.6s/);
    assert.match(parts.textContent, /eval_run\.page\.toolCallsNamed 11/);
    assert.equal(time.querySelector('.eval__over').textContent, '48.2s');
});

test('SQL 실행은 SQL 마다 잰 합이라 답 시간보다 클 수 있다 — 칸이 그 기준을 말한다', () => {
    assert.match(timeOf(0).querySelector('.eval__time-parts').outerHTML,
        /data-tooltip="eval_run\.page\.sqlExecTime\.tooltip"[^>]*>[^<]*eval_run\.page\.sqlExecTime 0\.6s/);
});

test('SQL 실행이 상한을 넘은 행도 툴팁은 그 부분에 하나만 달리고 넘은 사유와 합계 기준을 함께 말한다', () => {
    const parts = timeOf(2).querySelector('.eval__time-parts').outerHTML;
    assert.equal((parts.match(/data-tooltip=/g) || []).length, 1, parts);
    assert.match(parts, /class="eval__over" data-tooltip="[^"]*limitHit\.max[^"]*eval_run\.page\.sqlExecTime\.tooltip"/);
});

test('답 시간이 없는 행의 시간 칸은 이름 없이 줄표 하나다', () => {
    const time = timeOf(1);
    assert.equal(time.textContent, '—');
    assert.equal(time.querySelector('.eval__time-label'), null);
    assert.equal(time.querySelector('.eval__time-parts'), null);
});

test('돈 Workflow 가 있는 행의 [Trace] 는 앱 안의 그 발화 상세로 가고, 없는 행은 흐려 못 누르며 왜 없는지를 말한다', () => {
    const lastOf = i => { const cells = cellsOf(i); return cells[cells.length - 1]; };
    assert.ok(lastOf(0).classList.contains('admin-table__actions'));
    assert.equal(lastOf(0).querySelector('a').getAttribute('href'), '/admin/trace/workflows/wf-1');
    assert.equal(lastOf(1).querySelector('a'), null);
    const button = lastOf(1).querySelector('button');
    assert.ok(button.disabled);
    assert.equal(button.getAttribute('data-tooltip'), 'eval_run.page.noTrace');
});
