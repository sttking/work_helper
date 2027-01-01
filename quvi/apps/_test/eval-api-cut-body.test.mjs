// Purpose: boundary — the Eval reads are views of ReadEval, and a body over the tool's window comes back cut (bodyText, totalChars,
// nextOffset). The first piece names the piece length and the whole length, so the api module asks for the rest together by offset and
// joins them: a long Eval Case list reaches the screen whole without one round trip after another. A tool that stops answering midway
// rejects the read instead of handing the screen half a list.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { evalPage, serveEval, RUNS_ROOT } from './eval-page.mjs';

await evalPage({ root: RUNS_ROOT, address: '/admin/eval/runs' });
const { EvalAPI } = await import('../admin/core/eval-api.js');

const WINDOW = 40;
const lists = [{ universeId: 1, versionId: 100, writable: true, tests: Array.from({ length: 6 }, (_, i) => ({ id: 11 + i, displayNo: 1 + i, inputQuestion: 'question ' + i })) }];
const whole = JSON.stringify(lists);

function cut({ failAt, notes } = {}) {
    host.tools.ReadEval = args => {
        if (args.view !== 'cases') return host.toolError('refused');
        const from = args.offset || 0;
        if (failAt === from) return host.toolError('Service unavailable');
        const to = Math.min(whole.length, from + WINDOW);
        return { success: true, data: { view: 'cases', ...notes, totalChars: whole.length, offset: from,
            nextOffset: to < whole.length ? to : null, bodyText: whole.slice(from, to) } };
    };
}

test('잘려 온 몸은 나머지 조각을 offset 으로 함께 불러 한 덩어리로 잇는다 — 인자는 그대로, offset 만 다르다', async () => {
    cut();
    host.calls.length = 0;
    const first = await EvalAPI.evalCases({ q: 'sales' });
    assert.deepEqual(first, lists[0]);
    const asked = host.calls.filter(c => c.name === 'ReadEval').map(c => c.arguments);
    assert.equal(asked.length, Math.ceil(whole.length / WINDOW));
    assert.deepEqual(asked.map(a => a.offset), asked.map((_, i) => (i === 0 ? undefined : i * WINDOW)));
    assert.ok(asked.every(a => a.view === 'cases' && a.q === 'sales'));
});

test('빼놓은 Held-out 의 수는 잘려 온 몸에서도 목록에 실린다', async () => {
    cut({ notes: { heldOutNotShown: 2 } });
    assert.equal((await EvalAPI.evalCases({ q: 'held' })).heldOutNotShown, 2);
});

test('몸이 짧으면 한 번에 온다', async () => {
    serveEval({ cases: lists });
    host.calls.length = 0;
    assert.deepEqual(await EvalAPI.evalCases({}), lists[0]);
    assert.equal(host.calls.filter(c => c.name === 'ReadEval').length, 1);
});

test('조각 하나가 거절되면 읽기가 실패한다 — 반쪽 목록을 주지 않는다', async () => {
    cut({ failAt: WINDOW * 2 });
    await assert.rejects(() => EvalAPI.evalCases({ q: 'other' }), /Service unavailable/);
});
