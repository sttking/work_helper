// Purpose: incident — web_quvi eval-runs-poll-after-failure 이식. 2026-10-29 코드 리뷰(#2551): Eval Runs 가 실행 중인 run 을
// 다시 읽다 한 번 실패하면 다음 읽기를 걸지 않아, 탭을 숨겼다 보이거나 새로고침을 누르기 전까지 RUNNING → CANCELLED 가 목록에
// 보이지 않았다. 앱에서는 다른 화면이 서 있는 동안 다시 읽지 않는다 — 다시 서면 그때 읽는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { runsPage, settle } from './eval-page.mjs';

// 목록 다시 읽기(5초)만 손에 쥐고, 나머지 timer 는 그대로 돈다.
const realSetTimeout = globalThis.setTimeout;
const realClearTimeout = globalThis.clearTimeout;
const polls = new Map();
let nextPoll = 0;
globalThis.setTimeout = (fn, ms, ...args) => {
    if (ms !== 5000) return realSetTimeout(fn, ms, ...args);
    const id = 'poll-' + (++nextPoll);
    polls.set(id, fn);
    return id;
};
globalThis.clearTimeout = id => { if (polls.has(id)) polls.delete(id); else realClearTimeout(id); };
const firePoll = () => {
    assert.equal(polls.size, 1, '다시 읽기가 하나 걸려 있다');
    const [[id, fn]] = polls;
    polls.delete(id);
    fn();
};

/** ReadEval runPage 답 차례 — 'fail' 은 도구의 거절, 'throw' 는 호스트가 부르지 못함, 객체는 그 목록. */
const replies = [];
let listCalls = 0;
const page = (status) => ({ content: [{ id: 7, status, totalCount: 3, passCount: 1, triggeredBy: 'user1' }],
    totalElements: 1, totalPages: 1, triggeredByOptions: ['user1'] });
replies.push(page('RUNNING'));
const { doc } = await runsPage({ runList: () => {
    listCalls++;
    const r = replies.shift();
    if (r === 'throw') throw new Error('Failed to fetch');
    if (r === 'fail') return host.toolError('Service unavailable');
    return r;
} });
const shownStatus = () => doc.getElementById('evalRunsBody').querySelectorAll('.status-badge')
    .map(b => b.textContent);

test('실행 중인 run 을 다시 읽다 한 번 실패해도 다음 읽기를 걸어, 중지가 먹힌 것이 새로고침 없이 보인다', async () => {
    assert.deepEqual(shownStatus(), ['eval_result.history.status.running']);

    replies.push('fail');
    firePoll();
    await settle();
    // 지난 목록은 그대로 남는다 — 조용한 다시 읽기의 실패는 표를 비우지 않는다.
    assert.deepEqual(shownStatus(), ['eval_result.history.status.running']);

    replies.push('throw');
    firePoll();
    await settle();

    replies.push(page('CANCELLED'));
    firePoll();
    await settle();
    assert.deepEqual(shownStatus(), ['eval_result.history.status.stopped']);
    assert.equal(listCalls, 4);
    assert.equal(polls.size, 0, '실행 중인 run 이 없으면 더 읽지 않는다');
});

test('다른 화면이 서 있는 동안에는 다시 읽지 않는다', async () => {
    const { EvalRuns } = await import('../admin/eval/eval-runs.js');
    replies.push(page('RUNNING'));
    await EvalRuns.open();
    await settle();
    const before = listCalls;
    doc.getElementById('evalRuns-content').hidden = true;
    firePoll();
    await settle();
    assert.equal(listCalls, before, '숨은 화면은 읽지 않는다');
    assert.equal(polls.size, 0, '숨은 동안에는 다음 읽기도 걸지 않는다 — 다시 설 때 open 이 읽는다');
});
