// Purpose: boundary — the Suggestions screen's web_quvi addresses go out as the host's `tools/call` and come back in the shape
// web_quvi's REST answered: the queue, its Batch heads and counts with the screen's filters (empty ones not sent, page and size as
// offset and limit, loose only when true), one Suggestion, its card and its Gold SQL run by id alone (the Branch is the connection's — the
// address's versionId is not sent), and the Prospector default out of its settings area. Applying and dismissing are each one
// ReviewSuggestion — the shown arguments or the reason to discard — and come back as what the person chose; keeping it in the
// queue or declining rejects as kept, a card nobody could be asked about rejects with the server's words.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: key => key };
await host.connect();
const { SuggestionsAPI } = await import('../admin/core/suggestions-api.js');

function last(name) {
    return host.calls.filter(c => c.name === name).at(-1).arguments;
}

const judged = decision => () => ({ success: true, data: { decidedBy: 'user1', decision, result: {} } });

const data = d => ({ success: true, data: d });

test('목록·Batch 머리·수는 화면의 조건 그대로 ListSuggestions 의 view 로 가고, 쪽은 offset·limit 이 되고, 빈 조건은 보내지 않는다', async () => {
    host.tools.ListSuggestions = args => data(args.view === 'batches'
        ? { batches: [{ id: 'mcp-s1' }], total: 1, shownCount: 1, truncated: false, looseTotal: 4, names: { u: 'Kim' } }
        : args.view === 'counts' ? { cells: {}, byStatus: {}, bySource: {} }
            : { items: [{ id: 's-1' }], total: 41, shownCount: 1, truncated: true });

    assert.deepEqual(await SuggestionsAPI.request('/api/suggestions?status=PENDING&sort=SAME_TARGET&page=2&size=20&kind=EVAL_CASE&q=%EB%A7%A4%EC%B6%9C'),
        { content: [{ id: 's-1' }], totalElements: 41, totalPages: 3, number: 2, size: 20 });
    assert.deepEqual(last('ListSuggestions'),
        { view: 'list', status: 'PENDING', kind: 'EVAL_CASE', q: '매출', sort: 'SAME_TARGET', limit: 20, offset: 40 });

    await SuggestionsAPI.request('/api/suggestions?status=APPLIED&sort=RECENT&page=0&size=100&source=MCP&loose=true');
    assert.deepEqual(last('ListSuggestions'),
        { view: 'list', status: 'APPLIED', source: 'MCP', sort: 'RECENT', loose: true, limit: 100, offset: 0 });
    await SuggestionsAPI.request('/api/suggestions?status=PENDING&sort=RECENT&page=0&size=20&batch=mcp-s1&loose=false');
    assert.deepEqual(last('ListSuggestions'),
        { view: 'list', status: 'PENDING', sort: 'RECENT', batch: 'mcp-s1', limit: 20, offset: 0 });

    assert.deepEqual(await SuggestionsAPI.request('/api/suggestions/batches?status=PENDING&page=1&size=10&action=ADD'), {
        batches: { content: [{ id: 'mcp-s1' }], totalElements: 1, totalPages: 1, number: 1, size: 10 }, looseTotal: 4, names: { u: 'Kim' } });
    assert.deepEqual(last('ListSuggestions'), { view: 'batches', status: 'PENDING', action: 'ADD', limit: 10, offset: 10 });

    await SuggestionsAPI.request('/api/suggestions/counts?status=DISMISSED&batch=mcp-s1');
    assert.deepEqual(last('ListSuggestions'), { view: 'counts', status: 'DISMISSED', batch: 'mcp-s1' });
});

test('한 건은 view one, 카드와 Gold SQL 실행 확인은 ReviewSuggestion 의 preview 로 id 만 보낸다 — Branch 는 연결의 것이다', async () => {
    host.tools.ListSuggestions = args => args.id === 'wf-9'
        ? host.toolError('No Suggestion wf-9')
        : data({ items: [{ id: 'wf-1:MCP:0', status: 'DISMISSED' }], total: 1, shownCount: 1, truncated: false });
    host.tools.ReviewSuggestion = args => data(args.preview === 'changes'
        ? { message: 'Nothing was written or closed.', preview: 'changes',
            result: { changes: [{ field: 'description', current: 'a', suggested: 'b' }], note: null } }
        : { message: 'Nothing was written.', preview: 'goldSql', result: { ran: true, columns: ['N'], rows: [[1]], truncated: false } });
    const id = encodeURIComponent('wf-1:MCP:0');

    assert.equal((await SuggestionsAPI.request(`/api/suggestions/${id}`)).status, 'DISMISSED');
    assert.deepEqual(last('ListSuggestions'), { view: 'one', id: 'wf-1:MCP:0' });
    assert.equal((await SuggestionsAPI.request(`/api/suggestions/${id}/card?versionId=41`)).changes.length, 1);
    assert.deepEqual(last('ReviewSuggestion'), { id: 'wf-1:MCP:0', preview: 'changes' });
    assert.equal((await SuggestionsAPI.request(`/api/suggestions/${id}/run?versionId=41`)).ran, true);
    assert.deepEqual(last('ReviewSuggestion'), { id: 'wf-1:MCP:0', preview: 'goldSql' });

    await assert.rejects(SuggestionsAPI.request('/api/suggestions/wf-9'), /No Suggestion wf-9/);
    host.tools.ReviewSuggestion = () => host.toolError('Running a Suggestion\'s Gold SQL takes a Semantic Layer role');
    await assert.rejects(SuggestionsAPI.request(`/api/suggestions/${id}/run`), /Semantic Layer role/);
});

test('빈 큐 안내의 Prospector 기본값은 ReadProspector 의 prospector 영역 값이다', async () => {
    host.tools.ReadProspector = () => ({ success: true, data: { area: 'prospector',
        body: { ops: ['set'], value: { enabled: true, kinds: ['EVAL_CASE'] } } } });
    assert.deepEqual(await SuggestionsAPI.request('/api/admin/prospector/settings'),
        { universeDefault: { enabled: true, kinds: ['EVAL_CASE'] } });
    assert.deepEqual(last('ReadProspector'), { area: 'prospector' });
});

test('반영은 보이는 인자를 실은 ReviewSuggestion 하나이고, 사람이 고른 판정을 돌려준다 — versionId·confirm 은 보내지 않는다', async () => {
    host.tools.ReviewSuggestion = judged('apply');
    const decision = await SuggestionsAPI.post('/api/suggestions/s-1/apply',
        { versionId: 41, arguments: { name: 'net_sales', description: 'b' }, confirm: false });
    assert.equal(decision, 'apply');
    assert.deepEqual(last('ReviewSuggestion'), { id: 's-1', arguments: { name: 'net_sales', description: 'b' } });

    host.tools.ReviewSuggestion = judged('dismiss');
    assert.equal(await SuggestionsAPI.post('/api/suggestions/s-1/apply', { versionId: null, arguments: null }), 'dismiss');
    assert.deepEqual(last('ReviewSuggestion'), { id: 's-1' });
});

test('버림은 사유를 카드의 사유 칸에 채운 ReviewSuggestion 하나다 — 사유가 비면 싣지 않는다', async () => {
    host.tools.ReviewSuggestion = judged('dismiss');
    assert.equal(await SuggestionsAPI.post('/api/suggestions/s-2/dismiss', { note: 'duplicate' }), 'dismiss');
    assert.deepEqual(last('ReviewSuggestion'), { id: 's-2', dismissReason: 'duplicate' });
    await SuggestionsAPI.post('/api/suggestions/s-2/dismiss', { note: '' });
    assert.deepEqual(last('ReviewSuggestion'), { id: 's-2' });
});

test('큐에 남겼거나 물렸으면 kept 로, 물을 사람이 없었으면 서버의 말로, 거절은 그 말로 reject 한다', async () => {
    for (const decision of ['keep in the queue', 'cancel']) {
        host.tools.ReviewSuggestion = judged(decision);
        await assert.rejects(SuggestionsAPI.post('/api/suggestions/s-3/apply', {}), e => e.kept === true && /suggestions\.kept/.test(e.message));
    }
    host.tools.ReviewSuggestion = () => ({ success: true, data: { applied: false, suggestion: { kind: 'sl' },
        message: 'Not applied here. Deciding the Suggestion needs a person.' } });
    await assert.rejects(SuggestionsAPI.post('/api/suggestions/s-3/dismiss', { note: 'x' }),
        e => !e.kept && /needs a person/.test(e.message));
    host.tools.ReviewSuggestion = () => host.toolError('Suggestion s-3 is already APPLIED.');
    await assert.rejects(SuggestionsAPI.post('/api/suggestions/s-3/apply', {}), /already APPLIED/);
});

test('앱에 없는 주소는 부르지 않고 거절한다', async () => {
    const before = host.calls.length;
    await assert.rejects(SuggestionsAPI.request('/api/suggestions/s-1/other'), /Not served in the app/);
    await assert.rejects(SuggestionsAPI.post('/api/suggestions/eval-cases', {}), /Not served in the app/);
    assert.equal(host.calls.length, before);
});
