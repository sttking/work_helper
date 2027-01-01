// Purpose: property — the workflow detail's execution record, as web_quvi's TraceTimelineTest locks it: the tokens a turn counts,
// and where results attach. SQL attempts stand under the node quvi-data's reading names as their owner; an attempt with no owner
// (an old one with no end time) stays off the time axis. Discarded calls, received tables and the failure point are quvi-data's
// reading put on the rows as they are — the screen does not read the record again. Nodes after the turn count neither in the
// turn's elapsed time nor its tokens and stand below the end line without a bar.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { T0, at, node, gen, wire, attempts, tokens } from './trace-detail-page.mjs';

const { workflowOf, resultOf, TraceTimeline, Kind } = await import('../admin/trace/trace-timeline.js');

function timeline(w, result) {
    return new TraceTimeline(workflowOf(w), resultOf(result));
}

function reading(failedAt, discarded, ...list) {
    return { discardedCallIds: discarded, attempts: list.map(([index, nodeId, receivedItem]) => ({ index, nodeId, receivedItem })),
        failedAt, subRunOwners: {}, answerItem: null };
}

function tokenGen(from, to, input, output) {
    return gen('g' + from, from, to, { tokenUsage: tokens(input, output), hasPrompt: false, hasOutput: false });
}

const profileOf = list => ({ profile: '{"wall_clock_ms":0}', sqlAttempts: list });
const afterTurn = (id, name, from, to, gens = []) => node(id, name, from, to, gens, { afterTurn: true });
const errorNode = (id, name, from, to, gens = []) => node(id, name, from, to, gens, { nodeStatus: 'error' });

test('병렬 LLM 호출의 토큰은 호출마다 더한다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'classifyIntent', 1000, 5000, [tokenGen(1000, 5000, 100, 10)]),
        node('n-b', 'killjoy', 1000, 5000, [tokenGen(2000, 4000, 50, 5)]), node('n-c', 'sqlAgent', 6000, 9000)],
        ...profileOf(attempts({ sql: 'SELECT 1', execTimeMs: 2000, rowCount: 3, endedAt: 9000 })),
        reading: reading(null, [], [1, 'n-c', null]) }, 10000));
    assert.equal(t.inputTokens, 150);
    assert.equal(t.outputTokens, 15);
});

test('SQL 시도는 판독이 짚은 node 아래에 서고 실패한 턴은 그 시도를 짚는다', () => {
    const t = timeline(wire({ workflowStatus: 'error',
        nodes: [node('n-a', 'schemaLinking', 0, 2000, [tokenGen(0, 2000, 1, 1)]), errorNode('n-b', 'sqlAgent', 2000, 10000, [tokenGen(2000, 3000, 1, 1)])],
        ...profileOf(attempts({ sql: 'SELECT x', errorMessage: 'compile', endedAt: 3100 },
            { sql: 'SELECT y', execTimeMs: 6000, errorMessage: 'timeout', endedAt: 9500 })),
        reading: reading({ nodeId: 'n-b', attemptIndex: 2 }, [], [1, 'n-b', null], [2, 'n-b', null]) }, 10000));
    const sqlAgent = t.rows[1];
    // LLM 호출은 접히는 줄이 아니다 — node 막대 위 구간과 node 판의 탭으로만 보인다
    assert.deepEqual(sqlAgent.attempts.map(r => r.kind), [Kind.SQL, Kind.SQL]);
    assert.deepEqual(sqlAgent.calls.map(r => r.kind), [Kind.LLM]);
    assert.equal(sqlAgent.attempts[0].notRun, true);
    assert.equal(sqlAgent.attempts[1].startMs, 3500);
    assert.deepEqual(t.rows[0].attempts, []);
    // 한 줄 = node 하나 — 호출·시도는 제 줄을 갖지 않는다
    assert.ok(t.allRows.every(r => r.kind === Kind.NODE));
    assert.equal(t.failureParent, sqlAgent);
    assert.equal(t.failure.attempt.errorMessage, 'timeout');
    // 실패한 시도는 그 node 판의 SQL 탭에 있다 — 고르는 줄은 그 node 다
    assert.equal(t.selectedId, sqlAgent.id);
    assert.equal(t.failure.jumpId, sqlAgent.id);
});

test('turn 뒤 node 는 시간축과 토큰 합계에 들어가지 않고 종료 선 아래 행으로 선다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'respondent', 0, 4000, [tokenGen(0, 3900, 100, 10)]),
        afterTurn('n-r', 'labelReview', 4500, 9000, [tokenGen(4500, 9000, 800, 90)])] }, 4000));
    // 축은 턴의 것이다 — 늦게 끝난 호출이 턴의 시간을 늘리지 않는다.
    assert.equal(t.totalMs, 4000);
    assert.equal(t.inputTokens, 100);
    assert.equal(t.outputTokens, 10);
    assert.deepEqual(t.turnRows.map(r => r.name), ['respondent']);
    const review = t.afterTurnRows[0];
    assert.equal(review.name, 'labelReview');
    // 막대는 없고 턴 종료로부터의 시작 오프셋·제 소요·제 토큰만 있다.
    assert.equal(review.placed, false);
    assert.ok(review.calls.every(c => !c.placed));
    assert.equal(review.startMs, 500);
    assert.equal(review.durationMs, 4500);
    assert.equal(review.tokensText, '890');
    assert.ok(t.allRows.includes(review));
});

test('turn 종료보다 먼저 시작한 turn 뒤 node 도 오프셋 없이 종료 선 아래에 선다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'respondent', 0, 4000), afterTurn('n-r', 'labelReview', 3900, 6000)] }, 4000));
    const review = t.afterTurnRows[0];
    assert.equal(review.startMs, null);
    assert.equal(review.startText, null);
    assert.equal(t.totalMs, 4000);
    assert.equal(t.turnRows.length, 1);
});

test('turn 뒤 node 만 있는 행은 처음 고르는 행이 되지 않는다', () => {
    const t = timeline(wire({ nodes: [afterTurn('n-r', 'labelReview', 4500, 5000), node('n-a', 'respondent', 0, 4000)] }, 4000));
    assert.equal(t.selectedId, t.turnRows[0].id);
});

test('끝난 시각이 없는 옛 시도는 시간축 밖에 남는다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'sqlAgent', 0, 4000)],
        ...profileOf(attempts({ sql: 'SELECT 1', execTimeMs: 1500, rowCount: 1 })) }, 4000));
    assert.deepEqual(t.rows[0].attempts, []);
    assert.equal(t.unplacedAttempts.length, 1);
    // 품은 node 가 없는 시도는 제 줄을 갖는다
    assert.equal(t.unplacedAttempts[0].jumpId, t.unplacedAttempts[0].id);
    assert.equal(t.unplacedAttempts[0].placed, false);
    // 위치는 몰라도 실행 시간은 기록에 있다
    assert.equal(t.unplacedAttempts[0].durationText, '1.5초');
});

// 2026-10-19: 끝 시각이 없는 LLM 호출(아직 도는 턴·서버가 호출 도중 멈춘 턴)이 있으면 발화 상세가 통째로 열리지 않았다.
test('끝 시각이 없는 LLM 호출은 화면을 막지 않는다', () => {
    const inFlight = gen('g-open', 6000, null, { tokenUsage: JSON.stringify({ inputTokens: 40 }) });
    const t = timeline(wire({ workflowStatus: 'running', nodes: [node('n-a', 'classifyIntent', 0, 4000, [tokenGen(0, 4000, 100, 10)]),
        node('n-b', 'sqlAgent', 5000, 10000, [inFlight])] }, 10000));
    assert.equal(t.inputTokens, 140);
    const open = t.rows[1].calls[0];
    assert.equal(open.placed, false);
    assert.equal(open.durationText, null);
});

const record = (kind, ms) => ({ field: kind.toLowerCase() + ':' + ms, kind, recordedAt: at(ms) });

test('turn 기록은 단계가 아니라 탭의 건수에 들지 않고 따로 선다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'respondent', 0, 1000)],
        records: [record('ASSEMBLY', 0), record('RETRIEVAL', 1010), record('FINAL_STATE', 999)] }, 1000));
    assert.equal(t.stepCount, 1);
    assert.deepEqual(t.rows.map(r => r.kind), [Kind.NODE]);
    assert.ok(t.records.every(r => r.kind === Kind.RECORD));
    assert.deepEqual(t.records.map(r => r.name), [I18n.t('trace.record.ASSEMBLY'), 'Semantic Layer 검색', I18n.t('trace.record.FINAL_STATE')]);
    assert.ok(t.records.every(r => t.allRows.includes(r)));
    assert.ok(t.records.every(r => r.firstTab === 'record'));
});

test('돌지 않은 node 는 조립 기록의 순서대로 node 이름과 사유 표기로 서고, 표기가 없는 사유는 code 그대로다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'orchestrator', 0, 1000)],
        nodeSkips: { SCHEMA_LINKING: 'orchestrated', SQL_AGENT: 'a_reason_this_screen_does_not_know' } }, 1000));
    assert.deepEqual(t.skips, [
        { node: 'schemaLinking', reason: I18n.t('trace.run.skip.orchestrated') },
        { node: 'sqlAgent', reason: 'a_reason_this_screen_does_not_know' }]);
});

test('읽을 조립 기록이 없으면 돌지 않은 node 줄이 없다', () => {
    assert.deepEqual(timeline(wire({ nodes: [node('n-a', 'sqlAgent', 0, 1000)] }, 1000)).skips, []);
});

// 2026-11-30: 기록 단계를 켜면 retrieval 행이 turn 끝 무렵 시작해 수십 ms 걸린 것으로 적혀, 첫 sqlAgent 에서 불렸다는 같은 판의
// 검색 호출 표와 어긋났다(#8545). 그 시각은 turn 뒤에 기록을 쓴 때다.
test('turn 기록은 시작 시각과 소요 시간 없이 서고 turn 을 늘리지 않는다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'sqlAgent', 0, 1000)], records: [record('RETRIEVAL', 1040), record('FINAL_STATE', 1000)] }, 1000));
    const retrieval = t.records[0];
    assert.equal(retrieval.retrievalRecord, true);
    assert.equal(retrieval.placed, false);
    assert.equal(retrieval.startText, null);
    assert.equal(retrieval.durationText, null);
    assert.equal(t.records[1].retrievalRecord, false);
    assert.equal(t.records[1].placed, false);
    assert.equal(t.totalMs, 1000);
});

// 2026-10-19 미리보기: 변형이 붙은 이름("sqlAgent - DirectAnswer")에 설명 자리로 key 원문이 떴다.
test('node 설명은 이름의 앞 토막으로 찾고 문구가 없으면 비운다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'sqlAgent - DirectAnswer', 0, 500), node('n-b', 'somethingNew', 500, 1000)] }, 1000));
    assert.equal(t.rows[0].description, I18n.t('trace.node.sqlAgent'));
    assert.equal(t.rows[1].description, null);
});

test('node 행은 LLM 호출의 본문 유무를 보고 프롬프트·출력 탭을 세운다', () => {
    const t = timeline(wire({ nodes: [
        node('n-a', 'sqlAgent', 0, 2000, [gen('g-p', 0, 1000, { hasOutput: false }), gen('g-o', 1000, 2000, { hasPrompt: false })]),
        node('n-b', 'respondent', 2000, 4000, [tokenGen(2000, 3000, 1, 1)]),
        node('n-c', 'finalize', 4000, 4000)] }, 4000));
    const sqlAgent = t.rows[0];
    assert.deepEqual(sqlAgent.calls.map(r => r.generation.id), ['g-p', 'g-o']);
    assert.equal(sqlAgent.anyPrompt, true);
    assert.equal(sqlAgent.anyOutput, true);
    // 호출은 있지만 본문이 안 남은 node — 탭을 세우면 빈 판이 뜬다
    assert.equal(t.rows[1].anyPrompt, false);
    assert.equal(t.rows[1].anyOutput, false);
    assert.deepEqual(t.rows[2].calls, []);
});

test('사용자가 받은 표는 판독이 짚은 시도 행에 붙고 못 붙은 항목은 따로 남는다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'sqlAgent', 0, 8000)],
        ...profileOf(attempts({ sql: 'SELECT  a FROM t', errorMessage: 'timeout', endedAt: 2000 },
            { sql: 'select a\nfrom t;', execTimeMs: 500, rowCount: 3, endedAt: 4000 },
            { sql: 'SELECT b FROM u', execTimeMs: 200, rowCount: 0, endedAt: 6000 })),
        reading: reading(null, [], [1, 'n-a', null], [2, 'n-a', 1], [3, 'n-a', null]) }, 10000),
        { finalAnswer: '답', sqls: [{ index: 1, sql: 'SELECT a FROM t', rowCount: 3 }, { index: 2, sql: 'SELECT x FROM note_catalog', documentIndex: true, rowCount: 1 }] });
    const sqlAgent = t.rows[0];
    const [timedOut, succeeded, third] = sqlAgent.attempts;
    assert.equal(timedOut.result, null);
    assert.equal(succeeded.result.index, 1);
    assert.equal(third.result, null);
    assert.deepEqual(t.receivedRows, [succeeded]);
    assert.equal(sqlAgent.received, true);
    assert.deepEqual(t.looseResults.map(i => i.index), [2]);
});

const four = () => wire({ nodes: [node('n-a', 'sqlAgent', 0, 6000)],
    ...profileOf(attempts({ sql: 'SELECT a', execTimeMs: 100, rowCount: 2, endedAt: 1000 }, { sql: 'SELECT b', execTimeMs: 100, rowCount: 0, endedAt: 2000 },
        { sql: 'SELECT c', execTimeMs: 100, rowCount: 5, endedAt: 3000 }, { sql: 'SELECT d', execTimeMs: 100, rowCount: 0, endedAt: 4000 })),
    reading: { ...reading(null, [], [1, 'n-a', 1], [2, 'n-a', 2], [3, 'n-a', 3], [4, 'n-a', 4]), answerItem: 3 } }, 6000);

// 채팅의 데이터 판 탭이 부르는 이름과 같아야 두 화면이 같은 표를 같은 말로 가리킨다.
test('받은 표는 채팅 탭과 같은 이름으로 불린다', () => {
    const t = timeline(four(), { finalAnswer: '답', sqls: [{ index: 1, sql: 'SELECT a', rowCount: 2 },
        { index: 2, sql: 'SELECT b', error: { code: 'E', message: 'x' } }, { index: 3, sql: 'SELECT c', rowCount: 5 }, { index: 4, sql: 'SELECT d', rowCount: 0 }] });
    assert.deepEqual(t.receivedRows.map(r => r.receivedLabel), ['중간 조회 1', '중간 조회 2', '답의 표', '중간 조회 3']);
});

test('표가 하나뿐인 turn 은 받은 표에 이름을 붙이지 않는다', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'sqlAgent', 0, 4000)], ...profileOf(attempts({ sql: 'SELECT a', execTimeMs: 100, rowCount: 2, endedAt: 1000 })),
        reading: { ...reading(null, [], [1, 'n-a', 1]), answerItem: 1 } }, 4000), { finalAnswer: '답', sqls: [{ index: 1, sql: 'SELECT a', rowCount: 2 }] });
    assert.deepEqual(t.receivedRows.map(r => r.receivedLabel), [null]);
});

test('결과가 없는 turn 은 어느 행에도 표가 붙지 않는다', () => {
    const t = timeline(wire({ workflowStatus: 'error', nodes: [node('n-a', 'sqlAgent', 0, 4000)],
        ...profileOf(attempts({ sql: 'SELECT 1', execTimeMs: 100, rowCount: 1, endedAt: 1000 })), reading: reading(null, [], [1, 'n-a', null]) }, 4000), null);
    assert.deepEqual(t.receivedRows, []);
    assert.deepEqual(t.looseResults, []);
    assert.equal(t.rows[0].attempts[0].result, null);
    assert.equal(t.rows[0].received, false);
});

// quvi-data 가 버린 시도로 짚은 호출 — 화면은 줄에 재시도 수를, 판에 마지막 시도를 먼저 보인다.
test('같은 node 의 앞선 LLM 호출은 응답 오류로 버린 시도다 — 시도는 시작 순으로 번호가 붙는다', () => {
    const t = timeline(wire({ nodes: [
        node('n-a', 'sqlAgent - ExecuteSql', 0, 6000, [tokenGen(2000, 4000, 30, 3), tokenGen(0, 1000, 10, 1), tokenGen(1000, 2000, 20, 2)]),
        node('n-b', 'sqlAgent', 0, 1000, [tokenGen(500, 1000, 1, 1)])], reading: reading(null, ['g0', 'g1000']) }, 6000));
    const retried = t.rows[0];
    assert.equal(retried.retryCount, 2);
    assert.deepEqual(retried.calls.map(r => r.discarded), [true, true, false]);
    assert.deepEqual(retried.calls.map(r => r.index), [1, 2, 3]);
    assert.equal(retried.lastCall.startMs, 2000);
    // 버린 시도의 토큰도 그 회차가 쓴 것이다
    assert.equal(retried.tokensText, '66');
    const once = t.rows[1];
    assert.equal(once.retryCount, 0);
    assert.deepEqual(once.calls.map(r => r.discarded), [false]);
});

test('판은 출력부터 열고 Node 상태는 다른 본문이 없을 때만 연다 — SQL 을 시도한 첫 node 를 먼저 고른다', () => {
    const t = timeline(wire({ nodes: [
        node('n-a', 'schemaLinking', 0, 1000, [gen('g-a', 0, 1000)], { hasState: true }),
        node('n-b', 'sqlAgent', 1000, 2000, [gen('g-b', 1000, 2000, { hasOutput: false })]),
        node('n-c', 'finalize', 2000, 3000),
        node('n-d', 'label', 3000, 4000, [], { hasState: true })],
        ...profileOf(attempts({ sql: 'SELECT 1', execTimeMs: 10, rowCount: 1, endedAt: 2500 })), reading: reading(null, [], [1, 'n-c', null]) }, 4000));
    assert.deepEqual(t.rows.map(r => r.firstTab), ['output', 'prompt', 'sql', 'state']);
    assert.equal(t.selectedId, t.rows[2].id);
});

test('하위 발화의 node 는 판독이 짚은 node 아래에 부모 시간축 위치로 얹힌다 — 판독에 없는 하위는 얹지 않는다', () => {
    const parent = wire({ nodes: [node('n-a', 'classifyIntent', 0, 1000), node('n-b', 'askData', 1000, 9000)],
        reading: { ...reading(null, []), subRunOwners: { child: 'n-b' } } }, 10000);
    const child = workflowOf(wire({ workflowId: 'child', inputQuestion: '매출?', workflowStart: at(2000), workflowEnd: at(8000),
        nodes: [node('c-1', 'sqlAgent', 2000, 7000)] }));
    const t = timeline(parent);
    t.attachSubRun(child);
    assert.deepEqual(t.subRunsOf('n0'), []);
    assert.equal(t.subRunsOf('n1').length, 1);
    const sub = t.subRunsOf('n1')[0];
    // 막대는 하위 자신이 아니라 부모 턴 기준이다.
    assert.deepEqual(sub.rows.map(r => r.name), ['sqlAgent']);
    assert.equal(sub.rows[0].startMs, 2000);
    assert.equal(sub.rows[0].durationMs, 5000);

    const other = timeline(wire({ nodes: [node('n-a', 'classifyIntent', 0, 1000), node('n-b', 'askData', 1000, 9000)] }, 10000));
    other.attachSubRun(workflowOf(wire({ workflowId: 'child', workflowStart: at(3000), nodes: [node('c-1', 'sqlAgent', 3000, 4000)] })));
    assert.deepEqual(other.subRuns, []);
});

test('눈금은 축 길이로 고른 간격이고 0 부터 선다 — 시각은 T0 기준', () => {
    const t = timeline(wire({ nodes: [node('n-a', 'sqlAgent', 0, 5000)] }, 5000));
    assert.deepEqual(t.ticks.map(k => k.label), ['0', '1.0초', '2.0초', '3.0초', '4.0초', '5.0초']);
    assert.deepEqual(t.ticks.map(k => k.left), ['0.000%', '20.000%', '40.000%', '60.000%', '80.000%', '100.000%']);
    assert.equal(T0, '2026-01-01T10:00:00');
});
