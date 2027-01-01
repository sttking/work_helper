// Purpose: invariant — Suggestions 화면에서 Suggestion 하나는 제 주소(`?open=<번호>`)를 가진다. 그 주소는 목록 조건과 무관하게
// 그 하나를 연다(지금 목록에 없는 판정된 것도). 목록에서 열면 주소가 그 하나를 가리키고, 닫으면 주소에서 빠진다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 주소는 앱 안 주소(frame-history)이고, 한 건은 ListSuggestions 의 view one 이 읽는다.
// Rule: UX-I14
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { suggestionsPage, reads, readCalls, openAt, click, page, NO_COUNTS } from './suggestions-page.mjs';

const PENDING = { id: 'wf-1:MCP:0', status: 'PENDING', kind: 'SEMANTIC_LAYER', action: 'EDIT', tool: 'EditColumn',
    place: 'T.C', source: 'MCP', reason: 'r', arguments: {}, signals: [] };
const JUDGED = { id: 'wf-2:MCP:1', status: 'DISMISSED', kind: 'SEMANTIC_LAYER', action: 'EDIT', tool: 'EditColumn',
    place: 'T.D', source: 'MCP', reason: 'r', arguments: {}, signals: [] };

const { doc, Suggestions } = await suggestionsPage();
const { frameHistory, frameLocation, onFrameMove } = await import('../admin/core/frame-history.js');

const moves = [];
onFrameMove(address => moves.push(address));
const realPush = frameHistory.pushState;
const realReplace = frameHistory.replaceState;
const kinds = [];
frameHistory.pushState = function (...args) { kinds.push('push'); return realPush.apply(this, args); };
frameHistory.replaceState = function (...args) { kinds.push('replace'); return realReplace.apply(this, args); };

reads((name, args) => {
    if (name === 'CountSuggestions') return NO_COUNTS;
    if (name === 'GetSuggestionCard') return { changes: [] };
    if (name === 'GetSuggestion' && args.id === JUDGED.id) return JUDGED;
    return page([PENDING]);
});

const modalShown = () => !doc.getElementById('sgModal').classList.contains('modal--hidden');
const last = () => [kinds.at(-1), moves.at(-1)];

test('주소의 open 은 지금 목록에 없는 판정된 Suggestion 도 연다', async () => {
    await openAt(Suggestions, '/admin/suggestions?open=' + encodeURIComponent(JUDGED.id));

    assert.ok(readCalls('GetSuggestion').some(a => a.id === JUDGED.id),
        host.calls.map(c => c.name).join(', '));
    assert.equal(modalShown(), true);
    assert.ok(doc.getElementById('sgBody').innerHTML.includes('suggestions.decided'), doc.getElementById('sgBody').innerHTML);
});

test('목록에서 열면 주소가 그 하나를 가리키고, 닫으면 주소에서 빠진다 — 뒤로 가기는 목록을 다시 읽지 않고 창만 닫는다', async () => {
    await openAt(Suggestions, '/admin/suggestions');
    assert.equal(modalShown(), false);

    await click(doc, doc.querySelector('[data-sg-open]'));
    await host.settle();
    assert.equal(modalShown(), true);
    assert.deepEqual(last(), ['push', '/admin/suggestions?open=' + encodeURIComponent(PENDING.id)]);

    await click(doc, doc.getElementById('sgCloseBtn'));
    await host.settle();
    assert.equal(modalShown(), false);
    assert.deepEqual(last(), ['replace', '/admin/suggestions']);

    await click(doc, doc.querySelector('[data-sg-open]'));
    await host.settle();
    const reads = host.calls.length;
    realReplace.call(frameHistory, null, '', '/admin/suggestions');
    Suggestions.pop();
    await host.settle();
    assert.equal(frameLocation.search, '');
    assert.equal(modalShown(), false);
    assert.equal(host.calls.length, reads, host.calls.slice(reads).map(c => c.name).join(', '));
});
