// Purpose: boundary — the Analysis Evidence screen's reads and the people's names the screens show go out as the host's
// `tools/call` (to the operator tools' views, and to an operator tool's setting area for what no view reads) and come back in the shape web_quvi's
// REST answered: a page as the object it is, an operator-tool envelope opened, a body cut into windows read on to its end. Empty filters
// are not sent, the screen's condition names become the tools' argument names, and a refused call rejects with the server's words.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';

globalThis.window = globalThis;
await host.connect();
const { AnalysisEvidenceAPI, PeopleAPI } = await import('../admin/core/curation-api.js');

function last(name) {
    return host.calls.filter(c => c.name === name).at(-1).arguments;
}

// The Analysis Evidence reads are views of ListTables area analysisEvidence; the host routes each to its read.
function lastRead(name) {
    return host.readCalls.filter(c => c.name === name).at(-1).arguments;
}

test('Analysis Evidence 는 화면의 조건 이름을 도구의 인자로 옮기고 Universe 는 싣지 않는다', async () => {
    host.reads.GetAnalysisEvidenceSummary = () => ({ table: { name: 'orders' }, fragments: [], totalElements: 0 });
    host.reads.ListAnalysisEvidenceRecords = () => ({ rows: [], totalElements: 0, totalPages: 0 });
    await AnalysisEvidenceAPI.summary('orders', { from: '2026-12-01', to: '2026-12-16', userId: 'user', exactUser: 'true',
        channel: 'CHAT', universeId: '9' });
    assert.deepEqual(lastRead('GetAnalysisEvidenceSummary'),
        { table: 'orders', from: '2026-12-01', to: '2026-12-16', askedBy: 'user', exactUser: true, channel: 'CHAT' });
    assert.deepEqual(last('ListTables').area, 'analysisEvidence');
    assert.deepEqual(last('ListTables').view, 'summary');
    await AnalysisEvidenceAPI.records('J', 'a.id = b.id', { stage: 'used' }, { sort: '', page: 2, size: 50 });
    assert.deepEqual([last('ListTables').area, last('ListTables').view], ['analysisEvidence', 'records']);
    assert.deepEqual(lastRead('ListAnalysisEvidenceRecords'), { kind: 'J', key: 'a.id = b.id', stage: 'used', page: 2, size: 50 });
});

test('사람 이름은 operator tool ReadResources 의 users 영역 value.users 에서 id → 이름으로 읽고, 이름 없는 줄은 뺀다', async () => {
    host.tools.ReadResources = () => ({ success: true, data: { view: 'users', body: { ops: [], value: { users: [
        { id: 'user1', userNm: '사용자 1' }, { id: 'user2', userNm: '' }] } } } });
    assert.deepEqual([...await PeopleAPI.names()], [['user1', '사용자 1']]);
    assert.deepEqual(last('ReadResources'), { area: 'users' });
});

test('영역의 몸이 창으로 잘려 오면 nextOffset 을 따라 이어 읽어 풀고, 다 잇지 못하면 reject 한다', async () => {
    const whole = JSON.stringify({ ops: [], value: { users: [{ id: 'user1', userNm: '사용자 1' }] } });
    const window = (from, to) => ({ success: true, data: { view: 'users', totalChars: whole.length, offset: from,
        nextOffset: to < whole.length ? to : null, bodyText: whole.slice(from, to) } });
    host.tools.ReadResources = args => window(args.offset || 0, (args.offset || 0) + 30);
    const before = host.calls.length;
    assert.deepEqual([...await PeopleAPI.names()], [['user1', '사용자 1']]);
    const offsets = host.calls.slice(before).filter(c => c.name === 'ReadResources').map(c => c.arguments.offset);
    assert.deepEqual(offsets, [undefined, ...Array.from({ length: Math.ceil(whole.length / 30) - 1 }, (_, i) => (i + 1) * 30)]);
    host.tools.ReadResources = () => ({ success: true, data: { view: 'users', totalChars: 99, offset: 0, nextOffset: null, bodyText: '{"value":' } });
    await assert.rejects(PeopleAPI.names());
    host.tools.ReadResources = () => ({ success: true, data: { view: 'users', totalChars: 1e9, offset: 0, nextOffset: 5, bodyText: '{"val' } });
    await assert.rejects(PeopleAPI.names());
});

test('도구가 거절하면 그 말을 단 Error 로, 호스트가 부르지 못하면 호스트의 말로 reject 한다', async () => {
    host.reads.GetAnalysisEvidenceSummary = () => host.toolError('Analysis Evidence 를 볼 수 없습니다');
    await assert.rejects(AnalysisEvidenceAPI.summary('orders', {}), /Analysis Evidence 를 볼 수 없습니다/);
    host.reads.ListAnalysisEvidenceRecords = () => { throw new Error('host down'); };
    await assert.rejects(AnalysisEvidenceAPI.records('J', 'a.id = b.id', {}, {}), /host down/);
});
