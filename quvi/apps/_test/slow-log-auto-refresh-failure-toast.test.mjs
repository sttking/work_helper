// Purpose: incident — 2026-11 Slow Log 의 자동 새로고침을 켠 채 quvi-data 가 내려가 있으면 10초마다 실패 토스트가 새로 떴다(#7747).
// 자동 새로고침은 실패가 이어지는 동안 첫 번째만 알리고, 사람이 누른 조회는 매번 알린다. web_quvi 의 같은 시험을 앱으로 옮겼다 —
// 조회는 호스트의 GetLog view slowEvents 다. 앱에서는 화면을 떠나면(숨으면) 주기 조회가 멎는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { slowLogPage, toasts, settle } from './slow-log-page.mjs';

let down = true;
traceTools.slowEvents(() => down ? host.toolError('503')
    : { events: [], sources: [{ name: 'quvi', lines: 10, transport: 'SELF' }] });

// 10초를 기다리지 않는다 — 화면이 건 주기 콜백을 잡아 직접 부른다.
let tick = null;
globalThis.setInterval = (fn) => { tick = fn; return 1; };
globalThis.clearInterval = () => { tick = null; };

const { doc, SlowLog } = await slowLogPage();
await SlowLog.open();
await settle();

test('자동 새로고침이 연달아 실패하면 토스트는 한 번이고, 사람이 누른 조회는 매번 알린다', async () => {
    // 첫 조회(화면을 열 때)가 실패해 한 번 알렸다.
    assert.deepEqual(toasts, ['error']);

    const auto = doc.getElementById('slowAuto');
    auto.checked = true;
    await auto.dispatchEvent({ type: 'change' });
    assert.ok(tick, '자동 새로고침 주기가 걸려야 한다');

    for (let i = 0; i < 3; i++) { tick(); await settle(); }
    assert.equal(toasts.length, 1, '이미 알린 실패가 이어지는 동안 주기 조회는 조용하다');

    await doc.getElementById('slowRefresh').click();
    await settle();
    assert.equal(toasts.length, 2, '사람이 누른 조회는 실패를 다시 알린다');

    // 한 번 성공하면 다음 실패는 새 실패다.
    down = false;
    tick(); await settle();
    down = true;
    tick(); await settle();
    tick(); await settle();
    assert.equal(toasts.length, 3, '성공 뒤 첫 실패만 알린다');
});

test('앱: 화면이 숨으면 주기 조회가 멎고, 다시 서면 자동 새로고침은 꺼진 채다', async () => {
    const calls = host.calls.filter(c => c.name === 'GetLog').length;
    doc.getElementById('slow-log-content').hidden = true;
    tick(); await settle();
    assert.equal(host.calls.filter(c => c.name === 'GetLog').length, calls, '숨은 화면은 묻지 않는다');
    assert.equal(tick, null, '주기가 풀린다');
    assert.equal(doc.getElementById('slowAuto').checked, false);

    doc.getElementById('slow-log-content').hidden = false;
    down = false;
    await SlowLog.open();
    await settle();
    assert.equal(doc.getElementById('slowAuto').checked, false);
    assert.equal(tick, null);
});
