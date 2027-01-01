// Purpose: invariant — web_quvi eval-run-limit-hits 이식. 판정에 쓴 상한은 Eval Case 마다 다르고(Eval Case 값이 먼저, 빈
// 항목만 전역), Eval Run 상세는 그 run 의 전역 값만 안다. 그래서 머리는 상한이 Eval Case 마다 걸린다고 말하고, 상한에 걸린 행은 잰 값·
// 상한·그 상한을 정한 곳을 보인다. 호출 상한만 넘은 행은 Expected Call 을 어긴 것처럼 「기대와 다름」으로 읽히지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseLimitReason, limitSource, limitValue } from '../admin/eval/eval-limit-hits.js';
import { runPage } from './eval-page.mjs';

test('채점이 남긴 상한 사유는 무엇이·얼마로·어느 상한을 넘었는지로 읽히고, 다른 사유는 그대로 남는다', () => {
    assert.deepEqual(parseLimitReason('nl2sql_time=48210ms > max 30000ms; sql_exec_time=900ms > max 500ms (병렬 실행 — 대기시간 포함)'), {
        hits: [
            { kind: 'nl2sql', actual: 48210, max: 30000, turn: null, parallel: true },
            { kind: 'sqlExec', actual: 900, max: 500, turn: null, parallel: true },
        ],
        rest: null,
    });
    assert.deepEqual(parseLimitReason('턴0: total_tool_calls=14 > max 10 / 턴1: Expected Call 누락: ExecuteSql; ExecuteSql=6 > max 3'), {
        hits: [
            { kind: 'total', actual: 14, max: 10, turn: 0, parallel: false },
            { kind: 'tool', tool: 'ExecuteSql', actual: 6, max: 3, turn: 1, parallel: false },
        ],
        rest: '턴1: Expected Call 누락: ExecuteSql',
    });
    // 기대 Trajectory 사유도 한 턴 안에서 ` / ` 로 잇는다 — 접두 없는 조각의 상한은 앞 조각의 턴에 걸린 것이다.
    assert.deepEqual(parseLimitReason('턴0: Expected Call 누락: GetTableSchema / 턴1: Prohibited Call 이 실행됨: ListTables / Expected Call 누락: ExecuteSql; total_tool_calls=14 > max 10'), {
        hits: [{ kind: 'total', actual: 14, max: 10, turn: 1, parallel: false }],
        rest: '턴0: Expected Call 누락: GetTableSchema / 턴1: Prohibited Call 이 실행됨: ListTables / Expected Call 누락: ExecuteSql',
    });
    assert.deepEqual(parseLimitReason(null), { hits: [], rest: null });
});

test('그 상한을 정한 곳 — Tool 별 한도는 늘 Eval Case, 나머지는 전역 값과 같을 때만 전역이고, 스냅샷이 없으면 모른다', () => {
    const snap = { globalMaxNl2sqlTimeMs: 30000, globalMaxSqlExecTimeMs: null, globalMaxTotalToolCalls: 20 };
    assert.equal(limitSource({ kind: 'tool', max: 3 }, null), 'case');
    assert.equal(limitSource({ kind: 'nl2sql', max: 30000 }, snap), 'global');
    assert.equal(limitSource({ kind: 'sqlExec', max: 500 }, snap), 'case');
    assert.equal(limitSource({ kind: 'total', max: 10 }, snap), 'case');
    assert.equal(limitSource({ kind: 'nl2sql', max: 30000 }, null), null);
});

// 2026-12-01 #8570: 1ms 상한이 「상한 0.0s」로 적혀 Eval Case 에 0 이 든 것처럼 읽혔다.
test('1초 미만의 시간 값은 ms 로 적어 0 으로 반올림되지 않고, 1초부터는 초로 적는다', () => {
    globalThis.I18n = globalThis.I18n || { t: (key, ...args) => [key, ...args].join(' ') };
    assert.equal(limitValue({ kind: 'nl2sql' }, 1), '1ms');
    assert.equal(limitValue({ kind: 'sqlExec' }, 30), '30ms');
    assert.equal(limitValue({ kind: 'sqlExec' }, 999), '999ms');
    assert.equal(limitValue({ kind: 'nl2sql' }, 1000), '1.0s');
    assert.equal(limitValue({ kind: 'nl2sql' }, 3600), '3.6s');
});

// 2026-12-01 #8570: 음수 NL2SQL 시간 상한으로 Fail 된 run 의 행은 상한 줄이 아니라 날 사유 문자열로 남고, 머리의 상한에 걸린 Eval Case 수에서도 빠졌다.
test('저장 검사 전에 음수 상한으로 채점된 사유도 상한에 걸린 조각으로 읽힌다', () => {
    assert.deepEqual(parseLimitReason('nl2sql_time=5093ms > max -5ms; total_tool_calls=3 > max -1; ExecuteSql=2 > max -1'), {
        hits: [
            { kind: 'nl2sql', actual: 5093, max: -5, turn: null, parallel: false },
            { kind: 'total', actual: 3, max: -1, turn: null, parallel: false },
            { kind: 'tool', tool: 'ExecuteSql', actual: 2, max: -1, turn: null, parallel: false },
        ],
        rest: null,
    });
});

const side = (extra) => Object.assign({ bucket: 'FAIL', nl2sqlTimeMs: 48210, sqlExecTimeMs: 600, totalTimeMs: 52300, totalToolCalls: 11 }, extra);
const { doc } = await runPage({
    summary: {
        id: 7, status: 'COMPLETED', totalCount: 3, passCount: 0, failCount: 3,
        settingsSnapshot: { mode: 'sequential', globalMaxNl2sqlTimeMs: null, globalMaxSqlExecTimeMs: null, globalMaxTotalToolCalls: 10 },
    },
    cases: { rows: [
        { displayNo: 7, viewEvalCaseId: 1, viewDisplayNo: 7, question: 'q7', now: side({ timePassed: false, timeFailReason: 'nl2sql_time=48210ms > max 30000ms' }) },
        { displayNo: 12, viewEvalCaseId: 2, viewDisplayNo: 12, question: 'q12', now: side({ trajectoryPassed: false, trajectoryFailReason: 'ExecuteSql=6 > max 3' }) },
        { displayNo: 24, viewEvalCaseId: 3, viewDisplayNo: 24, question: 'q24', now: side({ trajectoryPassed: false, trajectoryFailReason: 'total_tool_calls=14 > max 10; Expected Call 누락: ExecuteSql' }) },
    ] }
});
const rowEls = () => doc.getElementById('evalRunBody').querySelectorAll('tr');

test('머리의 상한은 Eval Case 에 정한 값이 먼저이고 빈 항목만 전역을 따른다고 말하며, 상한에 걸린 Eval Case 수를 센다', () => {
    const cond = doc.getElementById('evalRunCond');
    assert.match(cond.textContent, /eval_run\.page\.limits\.lead/);
    assert.match(cond.textContent, /eval_run\.page\.limits\.inherit/);
    assert.match(cond.textContent, /eval_run\.page\.limits\.hitCount 3/);
    assert.ok(cond.querySelector('.info-tip'), '상한 이름 뒤의 i');
});

test('상한에 걸린 행은 잰 값 > 상한과 그 상한을 정한 곳을 보이고, 넘은 값을 수치 칸에서 칠한다', () => {
    const [r7, r12, r24] = rowEls();
    const hit7 = r7.querySelector('.eval__limit-hit').textContent;
    assert.match(hit7, /eval_run\.page\.limitHit\.nl2sql\s*48\.2s\s*>\s*eval_run\.page\.limitHit\.max 30\.0s/);
    assert.match(hit7, /eval_run\.page\.limitHit\.source\.case/);
    assert.equal(r7.querySelector('.eval__over').textContent, '48.2s');

    assert.match(r12.querySelector('.eval__limit-hit').textContent, /eval_run\.page\.limitHit\.tool ExecuteSql/);
    // Tool 별 한도는 전체 호출 수와 견줄 수 없다 — 전체 호출 수를 칠하지 않는다.
    assert.equal(r12.querySelector('.eval__over'), null);

    // 전역 값(10)과 같은 상한은 전역으로 읽는다.
    assert.match(r24.querySelector('.eval__limit-hit').textContent, /eval_run\.page\.limitHit\.source\.global/);
});

test('호출 상한만 넘은 행의 Trajectory 는 「상한 초과」이고, Expected Call 도 어겼으면 「기대와 다름」이다', () => {
    const [, r12, r24] = rowEls();
    assert.match(r12.textContent, /eval_run\.page\.trajectoryOver/);
    assert.match(r24.textContent, /eval_run\.page\.trajectoryOff/);
    // 상한 밖의 사유는 사유 칸에 그대로 남는다.
    assert.match(r24.querySelector('.eval__clamp').textContent, /Expected Call 누락: ExecuteSql/);
});
