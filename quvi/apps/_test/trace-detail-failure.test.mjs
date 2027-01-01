// Purpose: incident — what the workflow detail says about a turn that failed, as web_quvi's TraceDetailFailedTriesTest,
// TraceDetailRefusedAttemptSaysItOnceTest, TraceDetailNoAnswerRowTest and TraceFailureWireTest lock it.
// 2026-12-11 (#9993): an LLM gave three empty answers and sqlAgent ended in error; the try chips tagged only tries 1·2 '오류' so the
// try that ended the turn read as a success, and the band did not say how many times the node called again — the last try of a
// node that ended in error is tagged too, the band counts the tries, and when each try's category is recorded the chips and the
// band name it. 2026-12-13 (#10206): a refusal chip showed the code name 'guard_rule_refused' and the refusal sentence was drawn
// twice — the chip uses chat's name and the attempt pane says the sentence once. 2026-12-14 (#10367): the output tab of a node
// whose SQL was refused showed only the tool card under a 'completed' node — the output tab puts the refusal first and the node
// head flags the failed attempt. A completed agent turn with no stored result does not claim it ended in an error (#9424).
// The band reads the cause quvi-data recorded (category label, unknown category as its code, the user-facing message).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDetail, wire, node, gen, at, attempts } from './trace-detail-page.mjs';

// web_quvi TraceDetailFailedTriesTest#renderDetail — sqlAgent called the LLM three times; tries 1·2 were discarded.
function triesWorkflow(nodeStatus, ...outcomes) {
    const failed = nodeStatus === 'error';
    const c = outcomes.length ? outcomes : [null, null, null];
    return wire({
        inputQuestion: '매출', workflowType: 'NL2SQL', workflowStatus: failed ? 'error' : 'completed',
        nodes: [node('n-1', 'sqlAgent', 0, 3000, [gen('g1', 0, 900, { failureCategory: c[0] }), gen('g2', 1000, 1900, { failureCategory: c[1] }),
            gen('g3', 2000, 2900, { failureCategory: c[2] })], { nodeStatus })],
        reading: { discardedCallIds: ['g1', 'g2'], attempts: [], failedAt: failed ? { nodeId: 'n-1', attemptIndex: null } : null,
            subRunOwners: {}, answerItem: null },
        failure: failed ? { category: 'LLM_EMPTY_RESPONSE', message: 'user1 에게 간 문구', errorId: 'wf-1' } : null
    }, 3000);
}

const html = root => root.innerHTML;

test('node 를 오류로 끝낸 마지막 시도도 버린 시도와 같이 오류를 달고, 실패 띠는 모든 시도가 오류였음을 수와 함께 말한다', async () => {
    const { root } = await openDetail({ workflow: triesWorkflow('error') });
    for (const s of ['시도 1 · 오류', '시도 2 · 오류', '시도 3 · 오류', 'LLM 시도 3번 모두 오류', 'LLM 빈 응답']) assert.ok(html(root).includes(s), s);
});

test('다시 부르고 완료한 node 는 마지막 시도에 꼬리표가 없다', async () => {
    const { root } = await openDetail({ workflow: triesWorkflow('completed') });
    for (const s of ['시도 1 · 오류', '시도 2 · 오류', '시도 3<']) assert.ok(html(root).includes(s), s);
    assert.ok(!html(root).includes('시도 3 · 오류'));
    assert.ok(!html(root).includes('모두 오류'));
});

test('모두 같은 것으로 끝난 시도는 칩마다 그 이름을 달고 실패 띠에서 한 번 말한다', async () => {
    const empty = 'LLM_EMPTY_RESPONSE';
    const { root } = await openDetail({ workflow: triesWorkflow('error', empty, empty, empty) });
    for (const s of ['시도 1 · LLM 빈 응답', '시도 2 · LLM 빈 응답', '시도 3 · LLM 빈 응답', '시도 3번 모두 LLM 빈 응답']) {
        assert.ok(html(root).includes(s), s);
    }
    assert.ok(!html(root).includes('· 오류'));
    assert.ok(!html(root).includes('모두 오류'));
});

test('서로 다르게 끝난 시도는 실패 띠에 한 줄씩 선다', async () => {
    const { root } = await openDetail({ workflow: triesWorkflow('error', 'LLM_OUTPUT_LIMIT', null, 'LLM_EMPTY_RESPONSE') });
    for (const s of ['LLM 시도 3번 모두 오류', '<div>시도 1 · LLM 출력 한도에서 끊김</div>', '<div>시도 2 · 오류</div>', '<div>시도 3 · LLM 빈 응답</div>']) {
        assert.ok(html(root).includes(s), s);
    }
});

test('실패 띠는 quvi-data 가 남긴 사유를 분류 표기와 문구로 말하고, 모르는 분류는 code 그대로다 — [그 자리로] 는 실패한 node 를 고른다', async () => {
    let { root } = await openDetail({ workflow: triesWorkflow('error') });
    const band = root.querySelector('.hd-fail');
    assert.match(band.textContent, /원인\s*LLM 빈 응답 — user1 에게 간 문구/);
    assert.match(band.textContent, /sqlAgent 에서 실패했습니다/);
    await band.querySelector('[data-trace-jump]').click();
    assert.ok(root.querySelector('[data-row="n0"]').classList.contains('hd-wf__row--selected'));
    const w = triesWorkflow('error');
    w.failure = { category: 'FUTURE_CODE', message: null, errorId: null };
    ({ root } = await openDetail({ workflow: w }));
    assert.match(root.querySelector('.hd-fail').textContent, /원인\s*FUTURE_CODE/);
    ({ root } = await openDetail({ workflow: wire({ workflowStatus: 'error' }) }));
    assert.match(root.querySelector('.hd-fail').textContent, /오류로 끝났습니다/);
    assert.equal(root.querySelector('.hd-fail [data-trace-jump]'), null);
});

// web_quvi TraceDetailRefusedAttemptSaysItOnceTest#render — sqlAgent's SQL attempt 1 was refused; the result item is that attempt's.
const REFUSAL = 'Guard Rule forbid having 이 이 문장을 막았습니다';
const SQL = 'SELECT region, SUM(amount) FROM sales GROUP BY region HAVING SUM(amount) > 0';

function refusedWorkflow(error, withOutput) {
    return {
        workflow: wire({
            inputQuestion: '매출', workflowType: 'NL2SQL',
            nodes: [node('n-1', 'sqlAgent', 0, 3000, withOutput ? [gen('g-1', 100, 900, { hasPrompt: false, model: null })] : [])],
            profile: '{"wall_clock_ms":0}',
            sqlAttempts: attempts({ sql: SQL, execTimeMs: 10, rowCount: 1, errorMessage: error ? error.message : null, endedAt: 1000 }),
            reading: { discardedCallIds: [], attempts: [{ index: 1, nodeId: 'n-1', receivedItem: 1 }], failedAt: null, subRunOwners: {}, answerItem: null }
        }, 3000),
        result: { finalAnswer: '답', sqls: [{ index: 1, sql: SQL, documentIndex: false, loadName: null, error, rowCount: error ? null : 1,
            columns: [], rows: [] }] }
    };
}

test('막힌 시도는 결과 칩에 그 막힘의 이름을 달고 거절 문장을 한 번만 그린다', async () => {
    const { root } = await openDetail(refusedWorkflow({ code: 'guard_rule_refused', message: REFUSAL }, false));
    assert.ok(html(root).includes('>Guard Rule 거절</span>'));
    assert.ok(!html(root).includes('>guard_rule_refused<'));
    assert.equal(html(root).split(REFUSAL).length, 2);
});

test('화면이 이름을 모르는 code 는 실패로 서고 code 는 제목에 둔다', async () => {
    const { root } = await openDetail(refusedWorkflow({ code: 'compile_failed', message: REFUSAL }, false));
    assert.ok(html(root).includes('title="compile_failed">실패</span>'));
    assert.ok(!html(root).includes('>compile_failed<'));
});

test('출력 탭은 막힘 칩과 거절 문장을 tool 카드 앞에 세우고, node 머리에 실패한 시도 칩이 선다', async () => {
    const { root } = await openDetail({ ...refusedWorkflow({ code: 'guard_rule_refused', message: REFUSAL }, true),
        generation: () => ({ format: 'structured', prompt: null, fields: '{}', output: null, failure: null }) });
    const all = html(root);
    let output = all.slice(all.indexOf('data-dt-section="output"'));
    output = output.slice(0, output.indexOf('data-dt-section="sql"'));
    assert.ok(output.includes('>Guard Rule 거절</span>'));
    assert.ok(output.includes(REFUSAL));
    assert.ok(output.indexOf(REFUSAL) < output.indexOf('data-pf-output'));
    assert.ok(all.includes('SQL 시도 1건 실패'));
});

test('실패한 시도가 없는 node 에는 거절 줄도 머리 칩도 없다', async () => {
    const { root } = await openDetail(refusedWorkflow(null, true));
    assert.ok(!html(root).includes('SQL 시도 1건 실패'));
    assert.ok(!html(root).includes('hd-attempt__error'));
});

test('결과를 남기지 않은 완료 turn 은 오류·취소로 끝났다고 말하지 않고, 오류로 끝난 turn 만 기록된 답이 없다고 말한다', async () => {
    let { root } = await openDetail({ workflow: wire({ inputQuestion: '안녕', workflowStatus: 'completed' }) });
    assert.ok(html(root).includes('답을 결과로 따로 저장하지 않았습니다'));
    assert.ok(!html(root).includes('기록된 답이 없습니다'));
    ({ root } = await openDetail({ workflow: wire({ inputQuestion: '안녕', workflowStatus: 'error' }) }));
    assert.ok(html(root).includes('기록된 답이 없습니다'));
    assert.ok(!html(root).includes('답을 결과로 따로 저장하지 않았습니다'));
});

test('시간축 위의 시도는 그 끝 시각에서 실행 시간만큼 앞에 서고, 끝 시각이 없는 옛 시도는 따로 「시각 없는 시도」 줄로 선다', async () => {
    const { root } = await openDetail({ workflow: wire({
        nodes: [node('n-1', 'sqlAgent', 0, 4000)],
        sqlAttempts: attempts({ sql: 'SELECT 1', execTimeMs: 1500, rowCount: 1 }),
        profile: '{"wall_clock_ms":4000}'
    }, 4000) });
    const group = root.querySelectorAll('.hd-wf__group').map(g => g.textContent);
    assert.equal(group.length, 1, group.join());
    const row = root.querySelector('[data-row="sql-s1"]');
    assert.ok(row, html(root));
    assert.match(row.textContent, /1\.5초/);
    assert.equal(at(0), '2026-01-01T10:00:00.000');
});
