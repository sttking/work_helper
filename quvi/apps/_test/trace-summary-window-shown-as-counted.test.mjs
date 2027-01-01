// Purpose: invariant — web_quvi TraceSummaryWindowShownAsCountedTest, moved with the screen: the window field of Trace's summary
// shows the window the summary actually counted. A value past the cap shows as the cut window, and with nothing typed the field
// is empty. The summary never filters the list, and when it cannot be read the list still stands.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { tracePage, lastCall, tracePageOf } from './trace-page.mjs';
import { traceRequest, traceFields } from '../admin/trace/trace-conditions.js';

const fields = (since, counted) => {
    const req = traceRequest(new URLSearchParams(since ? { since } : {}), '2026-12-16');
    return traceFields(req, { since: counted, from: '2026-12-16T10:00:00', turns: 0, errors: 0, signals: 0 }, '2026-12-16');
};

test('상한을 넘은 창은 깎인 창으로 보인다', () => {
    assert.equal(fields('90d', '30d').filterSince, '30d');
});

test('친 값이 없으면 칸은 비어 있다', () => {
    assert.equal(fields(null, '10m').filterSince, null);
});

// ── 앱 위에서 ──

let summary = { since: '30d', from: '2026-11-16T10:05:30', turns: 87, errors: 5, signals: 0 };
traceTools.workflows(() => tracePageOf([]));
traceTools.summary(() => summary);
const doc = await tracePage('/admin/trace?view=workflow&since=90d&status=completed');
const { TraceList } = await import('../admin/trace/trace-list.js');

test('앱: 요약은 친 창으로 묻고, 칸에는 센 창이, 숫자 곁에는 그 범위의 이름이 선다 — 목록은 요약으로 거르지 않는다', async () => {
    await TraceList.open();
    assert.deepEqual(lastCall('ListWorkflows', 'summary'), { view: 'summary', since: '90d' });
    assert.equal(lastCall('ListWorkflows', 'workflows').since, undefined);
    assert.equal(doc.querySelector('.trace-summary__since').getAttribute('value'), '30d');
    assert.equal(doc.querySelector('.trace-summary__label').textContent, '최근 30d');
    const metrics = doc.querySelectorAll('.trace-summary__metric');
    assert.deepEqual(metrics.map(a => a.querySelector('b').textContent), ['87', '5', '0']);
    // 숫자를 누를 때만 그 창이 목록 조건이 된다 — 그 시점의 절대 시각(분까지)으로 굳어 링크가 공유된다.
    const errors = new URL(metrics[1].getAttribute('href'), 'http://app').searchParams;
    assert.deepEqual(Object.fromEntries(errors), { view: 'workflow', since: '30d', startFrom: '2026-11-16T10:05', status: 'error' });
    assert.match(metrics[1].getAttribute('class'), /trace-metric--alert/);
    assert.match(metrics[2].getAttribute('class'), /trace-metric--quiet/);
    assert.equal(doc.querySelector('.trace-summary__idle'), null);
});

test('앱: 발화가 없는 창은 0 오류와 다른 사실이라 한 줄을 덧붙인다', async () => {
    summary = { since: '10m', from: '2026-12-16T10:00:00', turns: 0, errors: 0, signals: 0 };
    await TraceList.open();
    assert.equal(doc.querySelector('.trace-summary__idle').textContent, '아직 turn 없음');
});

test('앱: 요약을 못 읽어도 목록은 뜬다 — 요약 자리만 없다', async () => {
    traceTools.summary(() => host.toolError('summary down'));
    await TraceList.open();
    assert.equal(doc.querySelector('.trace-summary'), null);
    assert.ok(doc.querySelector('table.trace-table--workflow'));
    assert.equal(doc.querySelector('.admin-table-empty p').textContent, '결과 없음');
});
