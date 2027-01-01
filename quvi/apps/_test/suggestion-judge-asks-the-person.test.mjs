// Purpose: invariant — on the Suggestions screen a person applies or discards, and the server asks that person what to do: [반영]
// and [버림…] each send one ReviewSuggestion with what the screen shows (the arguments, or the reason typed), nothing more, and
// the screen closes the Suggestion only as the person chose on the host's question — keeping it in the queue closes nothing.
// What else an edit changes is asked by the server, not by a second question of the screen. Someone who only reads the queue
// (Auditor) gets neither handle and no Gold SQL run.
// Replaces web_quvi's suggestion-apply-cascade-shows-impact: in the app the cascade question is the server's (ReviewSuggestion's
// second elicitation), so the screen no longer draws it.
// Rule: SG-I14
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { suggestionsPage, reads, judging, readCalls, openAt, click, page, toasts, NO_COUNTS } from './suggestions-page.mjs';

const EDIT = { id: 's-1', status: 'PENDING', kind: 'SEMANTIC_LAYER', action: 'EDIT', tool: 'EditColumn', place: 'T.C',
    source: 'MCP', reason: 'r', arguments: { table: 'T', column: 'C', description: 'better' }, signals: [] };
const ADD_CASE = { id: 's-2', status: 'PENDING', kind: 'EVAL_CASE', action: 'ADD', tool: 'SuggestAddEvalCase', place: 'q',
    source: 'PROSPECTOR', reason: 'r', arguments: { question: 'q', goldSql: 'SELECT 1' }, signals: [] };

reads(name => {
    if (name === 'CountSuggestions') return NO_COUNTS;
    if (name === 'GetSuggestionCard') return { changes: [{ field: 'description', current: 'old', suggested: 'better' }] };
    if (name === 'CheckSuggestionGoldSql') return { ran: true, columns: ['N'], rows: [[1]], truncated: false };
    return page([EDIT, ADD_CASE]);
});

const { doc, Suggestions } = await suggestionsPage();
const { useRoles } = await import('../admin/core/roles.js');
const asked = [];
globalThis.ConfirmDialog = { show: async (message, opts) => { asked.push([message, opts]); return true; } };

const modalShown = () => !doc.getElementById('sgModal').classList.contains('modal--hidden');
const judged = decision => () => ({ success: true, data: { decidedBy: 'user1', decision, result: {} } });
// A preview (the card's content, the Gold SQL run) is also a ReviewSuggestion call — the judgements are those without one.
const reviews = () => host.calls.filter(c => c.name === 'ReviewSuggestion' && !c.arguments.preview).map(c => c.arguments);

async function view(roles, item) {
    useRoles(roles);
    asked.length = 0;
    toasts.length = 0;
    host.calls.length = 0;
    await openAt(Suggestions, '/admin/suggestions');
    const index = [EDIT, ADD_CASE].indexOf(item);
    await click(doc, doc.querySelectorAll('[data-sg-open]').find(b => b.dataset.sgOpen === String(index)));
    await host.settle();
    assert.equal(modalShown(), true);
}

test('[반영] 은 화면이 한 번 묻고 보이는 인자로 ReviewSuggestion 을 한 번 부른다 — 사람이 반영을 고르면 닫고 큐를 다시 읽는다', async () => {
    await view(['SL_EDITOR'], EDIT);
    assert.match(doc.getElementById('sgBody').innerHTML, /quvibot-tool__diff-old">- old<.*quvibot-tool__diff-new">\+ better</,'지금 값 → 바꿀 값');
    judging(judged('apply'));

    await click(doc, doc.getElementById('sgApplyBtn'));
    await host.settle();

    assert.equal(asked.length, 1, asked.map(a => a[0]).join(' / '));
    assert.match(asked[0][0], /^suggestions\.confirm\.edit EditColumn T\.C/);
    assert.deepEqual(reviews(), [{ id: 's-1', arguments: EDIT.arguments }]);
    assert.equal(modalShown(), false);
    assert.ok(toasts.some(([m, t]) => /^suggestions\.applied/.test(m) && t === 'success'), JSON.stringify(toasts));
    assert.ok(readCalls('ListSuggestionQueue').length > 0, 'the queue is read again');
});

test('물음에서 큐에 남기면 아무것도 닫지 않고 창이 그대로다', async () => {
    await view(['SL_EDITOR'], EDIT);
    judging(judged('keep in the queue'));

    await click(doc, doc.getElementById('sgApplyBtn'));
    await host.settle();

    assert.equal(modalShown(), true);
    assert.deepEqual(toasts, [['suggestions.kept', 'info']]);
    assert.equal(readCalls('ListSuggestionQueue').length, 1, 'only the first read');
});

test('[버림…] 은 사유 칸을 열고, 한 번 더 누르면 적은 사유를 실은 ReviewSuggestion 하나다', async () => {
    await view(['UNIVERSE_ADMIN'], EDIT);
    judging(judged('dismiss'));

    await click(doc, doc.getElementById('sgDismissBtn'));
    assert.equal(doc.getElementById('sgDismissBox').hidden, false);
    assert.deepEqual(reviews(), []);
    doc.getElementById('sgDismissNote').value = 'duplicate';
    await click(doc, doc.getElementById('sgDismissBtn'));
    await host.settle();

    assert.deepEqual(reviews(), [{ id: 's-1', dismissReason: 'duplicate' }]);
    assert.equal(asked.length, 0, 'the screen asks nothing before a discard — the host does');
    assert.equal(modalShown(), false);
    assert.ok(toasts.some(([m]) => m === 'suggestions.dismissed'), JSON.stringify(toasts));
});

test('새 Eval Case 는 판정하는 사람에게 Gold SQL 을 돌려 보이고, 읽기만 하는 Auditor 에게는 반영·버림도 실행도 없다', async () => {
    await view(['SL_EDITOR'], ADD_CASE);
    assert.ok(readCalls('CheckSuggestionGoldSql').some(a => a.id === 's-2'));
    assert.match(doc.getElementById('sgRun').innerHTML, /suggestions\.run\.ok/);

    await view(['AUDITOR'], ADD_CASE);
    assert.equal(doc.getElementById('sgApplyBtn').hidden, true);
    assert.equal(doc.getElementById('sgDismissBtn').hidden, true);
    assert.equal(doc.getElementById('sgRun'), null);
    assert.equal(readCalls('CheckSuggestionGoldSql').length, 0);
});
