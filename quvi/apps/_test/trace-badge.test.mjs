// Purpose: invariant — the rail's Trace dot says only what the server judged, as web_quvi's trace-badge.js: it stands when the
// error-spike read says alerting, with the count and window in its title, and empties otherwise; a failed read changes nothing
// and shows no error; with no Trace row (the person's roles do not open Trace) it never asks; it asks again when the frame
// becomes visible and not while hidden.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { tracePage, alerts } from './trace-page.mjs';

const doc = await tracePage('/admin/trace');
const { TraceBadge } = await import('../admin/core/trace-badge.js');

let spike = { errors: 7, alerting: true, window: '5m', threshold: 5 };
host.tools.ListWorkflows = () => ({ success: true, data: spike });
const asked = () => host.calls.filter(c => c.name === 'ListWorkflows').length;
const badge = () => doc.getElementById('traceErrorBadge');

test('레일에 Trace 줄이 없으면 묻지 않는다', async () => {
    const stop = TraceBadge.start();
    await host.settle();
    stop();
    assert.equal(asked(), 0);
});

test('몰리는 중이면 점이 서고 건수·창은 title 이 말한다, 아니면 점을 비운다', async () => {
    doc.body.innerHTML = '<span class="gnb-badge gnb-badge--alert" id="traceErrorBadge"></span>';
    const stop = TraceBadge.start();
    await host.settle();
    assert.equal(badge().textContent, '7');
    assert.equal(badge().getAttribute('title'), '최근 5m 동안 오류 7건');
    spike = { errors: 2, alerting: false, window: '5m', threshold: 5 };
    await TraceBadge.load();
    await host.settle();
    assert.equal(badge().textContent, '');
    assert.equal(badge().getAttribute('title'), null);
    stop();
});

test('읽기가 실패하면 점은 그대로이고 알리지 않는다', async () => {
    spike = { errors: 9, alerting: true, window: '5m', threshold: 5 };
    await TraceBadge.load();
    await host.settle();
    host.tools.ListWorkflows = () => host.toolError('Service Unavailable');
    alerts.length = 0;
    await TraceBadge.load();
    await host.settle();
    assert.equal(badge().textContent, '9');
    assert.deepEqual(alerts, []);
});

test('화면이 숨은 동안은 묻지 않고, 다시 보이면 곧바로 묻는다', async () => {
    host.tools.ListWorkflows = () => ({ success: true, data: { errors: 0, alerting: false, window: '5m', threshold: 5 } });
    doc.hidden = true;
    const stop = TraceBadge.start();
    await host.settle();
    const before = asked();
    doc.hidden = false;
    doc.dispatchEvent({ type: 'visibilitychange' });
    await host.settle();
    assert.equal(asked(), before + 1);
    assert.equal(badge().textContent, '');
    stop();
});
