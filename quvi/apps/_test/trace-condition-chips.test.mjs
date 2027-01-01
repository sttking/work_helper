// Purpose: invariant — Trace says which conditions its list is filtered by: every condition the current tab applies stands as a
// chip that removes only itself, a condition only carried for another tab does not, and without one there is no chip row. The
// other fields wait in the [조건 더하기] panel; what was changed there and not applied is undone when the panel closes, so a later
// Search never carries a value nobody can see.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { traceTools } from './trace-tools.mjs';
import { tracePage, tracePageOf } from './trace-page.mjs';

traceTools.workflows(() => tracePageOf([]));
traceTools.sessions(() => tracePageOf([]));
traceTools.summary(({ since }) => ({ since: since || '10m', from: '2026-12-16T10:00:00', turns: 1, errors: 0, signals: 0 }));

const doc = await tracePage('/admin/trace', { roles: ['SYSTEM_ADMIN'] });
const { TraceList } = await import('../admin/trace/trace-list.js');
const { frameHistory, frameLocation } = await import('../admin/core/frame-history.js');

const root = () => doc.getElementById('history-content');
const chips = () => root().querySelectorAll('.trace-chip__text').map(c => c.textContent);
const panel = () => root().querySelector('#traceMorePanel');
const more = () => root().querySelector('#traceMore');

async function openAt(address) {
    frameHistory.pushState(null, '', address);
    // Statistics 의 몸은 이 시험의 것이 아니다 — 조건 줄은 그 몸을 읽기 전에 선다.
    await TraceList.open().catch(() => {});
}

test('걸린 조건이 없으면 칩 줄도 없다 — 질문과 기간은 제 칸이 말한다', async () => {
    await openAt('/admin/trace?view=workflow&days=30&question=q');
    assert.equal(root().querySelector('.trace-chips'), null);
    assert.equal(panel().hidden, true);
});

test('걸린 조건마다 칩 하나이고 × 는 그 조건만 뺀다', async () => {
    await openAt('/admin/trace?view=workflow&days=30&userId=user2&channel=CHAT&status=error&hasSignal=true&page=2');
    assert.deepEqual(chips(), ['사용자 ID user2', '종류 Chat', '상태 오류', '신호 있는 것만']);
    const href = root().querySelector('a[data-drop="status"]').getAttribute('href');
    assert.deepEqual(Object.fromEntries(new URLSearchParams(href.split('?')[1])),
        { view: 'workflow', days: '30', userId: 'user2', channel: 'CHAT', hasSignal: 'true' });
});

test('계정 일치는 사용자 칩을 대신한다 — 같은 사용자를 두 번 말하지 않는다', async () => {
    await openAt('/admin/trace?view=workflow&userId=user2&exactUser=true');
    assert.deepEqual(chips(), ['계정 일치 user2']);
});

test('그 탭에 걸리지 않고 값만 실린 조건은 칩으로 서지 않는다', async () => {
    await openAt('/admin/trace?view=session&userId=user2&exactUser=true&status=error&channel=CHAT&hasSignal=true&queryType=GROUPED&group=g1&groupLabel=G');
    assert.deepEqual(chips(), ['사용자 ID user2']);
});

test('Statistics 가 비워 둔 종류 대신 거는 기본값은 보이되 풀 수 없다', async () => {
    await openAt('/admin/trace?view=stats&excludeStarter=true&status=error');
    assert.deepEqual(chips(), ['종류 사용자 질문(Chat·API·MCP)', 'Starter Question 제외']);
    assert.equal(root().querySelector('a[data-drop="channel"]'), null);
    assert.ok(root().querySelector('a[data-drop="excludeStarter"]'));
});

test('판을 적용 없이 닫으면 바꾼 값이 되돌아가고, 적용하면 주소에 실린다', async () => {
    await openAt('/admin/trace?view=workflow&status=error');
    const status = () => root().querySelector('select[name="status"]');
    const signal = () => root().querySelector('input[name="hasSignal"]');
    const closers = [
        () => doc.dispatch('click', root().querySelector('.admin-table-empty')),
        () => doc.dispatch('keydown', status(), { key: 'Escape' }),
        () => doc.dispatch('click', more())
    ];
    for (const close of closers) {
        await doc.dispatch('click', more());
        assert.equal(panel().hidden, false);
        assert.equal(more().getAttribute('aria-expanded'), 'true');
        status().value = 'waiting';
        signal().checked = true;
        await doc.dispatch('click', status());
        assert.equal(panel().hidden, false, '판 안을 눌러도 닫히지 않는다');
        await close();
        assert.equal(panel().hidden, true);
        assert.equal(more().getAttribute('aria-expanded'), 'false');
        assert.equal(status().value, 'error');
        assert.equal(signal().checked, false);
    }

    for (const apply of ['.trace-more__set', '.admin-filter-actions [data-trace-submit]']) {
        await openAt('/admin/trace?view=workflow&status=error');
        await doc.dispatch('click', more());
        status().value = 'waiting';
        await doc.dispatch('click', root().querySelector(apply));
        assert.equal(new URLSearchParams(frameLocation.search).get('status'), 'waiting', apply);
        assert.deepEqual(chips(), ['상태 응답 대기']);
    }
});
