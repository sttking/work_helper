// Purpose: property — Resources Version 변경 이력은 하루를 머리 하나로 묶고, 머리의 건수는 그날의 것이 다 보일 때만 적는다. 쪽 끝에
// 걸린 날의 나머지는 옆 쪽에 있을 수 있어, 이 쪽의 것만 센 수는 그날의 건수가 아니다. 기간은 서버가 하루를 가르는 시계로 센다.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host, rv, historyCalls, resourcesVersionsPage } from './resources-versions-page.mjs';

const { doc, screen } = await resourcesVersionsPage();
const { frameHistory, frameLocation } = await import('../admin/core/frame-history.js');

const cv = name => doc.querySelector(`[data-cv="${name}"]`);
const view = (id, at) => ({ number: '#' + id, group: 'mcpServer', restorable: false, notRestorable: 'current',
    entry: { id, at, actor: 'user1', kind: 'MCP_SERVER', key: 'mcp:' + id, label: 'sample', op: 'CREATE', before: null, after: { name: 'a' } } });
// 브라우저 시간대로 가르므로 어느 시간대에서 돌아도 같은 날인 한낮의 벽시계로 짓는다.
const at = (day, hour) => new Date(2026, 11, day, hour).toISOString();
const ROWS = [view('6', at(8, 13)), view('5', at(8, 12)), view('4', at(5, 12))];
const days = () => doc.querySelectorAll('.checkpoint-log__day').map(d => d.querySelectorAll('span').map(s => s.textContent));

async function openAt(search, page) {
    rv.list = () => page;
    frameHistory.replaceState(null, '', '/admin/resources-versions' + search);
    await screen.open();
    await host.settle();
}

beforeEach(() => { host.calls.length = 0; });

test('같은 날의 줄은 머리 하나 아래 서고, 한 쪽에 다 실리면 날마다 건수를 적는다', async () => {
    await openAt('', { total: 3, items: ROWS });
    assert.deepEqual(days(), [['resources_version.dayCount 2'], ['resources_version.dayCount 1']]);
    assert.equal(doc.querySelectorAll('.checkpoint-log__row').length, 3);
});

test('옆 쪽으로 이어질 수 있는 날은 건수를 적지 않는다', async () => {
    await openAt('', { total: 120, items: ROWS });
    assert.deepEqual(days(), [['resources_version.dayCount 2'], []], 'the last day of the first page may go on');
    await openAt('?page=3', { total: 103, items: ROWS });
    assert.deepEqual(days(), [[], ['resources_version.dayCount 1']], 'the first day of the last page may have begun before');
});

test('기간을 고르면 바로 그 첫날부터 읽고, 직접 고르기는 걸려 있던 날짜로 연다', async () => {
    const day = ago => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul' }).format(new Date(Date.now() - ago * 86400000));
    await openAt('', { total: 0, items: [] });
    host.calls.length = 0;
    cv('period').value = '7';
    cv('period').dispatchEvent({ type: 'change' });
    await host.settle();
    assert.deepEqual(historyCalls(), [{ page: 0, size: 50, from: day(6) }]);
    assert.equal(frameLocation.search, '?days=7');

    cv('period').value = 'custom';
    cv('period').dispatchEvent({ type: 'change' });
    await host.settle();
    assert.equal(cv('range').hidden, false);
    assert.deepEqual([cv('from').value, cv('to').value], [day(6), day(0)]);
    assert.deepEqual(historyCalls()[1], { page: 0, size: 50, from: day(6), to: day(0) });
});
