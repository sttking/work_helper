// Purpose: incident — 2026-11 Slow Log 의 자동 새로고침 조회가 느린 quvi-data 에 걸려 있는 동안 신호 필터를 ERROR 로 바꾸면,
// 늦게 도착한 앞 조회(지연 신호 목록)가 ERROR 목록을 덮어써 표가 빈 상태로 보였다(#7747).
// 마지막에 보낸 조회의 응답만 그리고, 주기 조회는 앞 조회가 끝나기 전이면 요청을 더 보내지 않는다. web_quvi 의 같은 시험을 앱으로
// 옮겼다 — 조회는 호스트의 GetLog view slowEvents 이고, ERROR 는 그 도구의 kind 인자다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { slowLogPage, settle } from './slow-log-page.mjs';

// 응답을 테스트가 원하는 순서로 돌려준다.
const pending = [];
traceTools.slowEvents((args) => new Promise((resolve) => pending.push({ args, resolve })));
// 기록된 소스가 quvi 하나뿐인 배포 — 화면은 소스마다 한 번씩 부르므로 조회 하나가 호출 하나다.
const respond = (req, events) => req.resolve({ events, sources: [{ name: 'quvi', lines: 10, transport: 'SELF' }] });
const line = (kind, n) => ({ kind, source: 'quvi', raw: kind + ' ' + n, message: kind + ' ' + n,
    time: '2026-11-25 10:00:0' + n + '.000', thread: 't', elapsedMs: 3000 });

let tick = null;
globalThis.setInterval = (fn) => { tick = fn; return 1; };
globalThis.clearInterval = () => { tick = null; };

const { doc, SlowLog } = await slowLogPage();
const { frameHistory } = await import('../admin/core/frame-history.js');
SlowLog.open();
await settle();

test('늦게 온 앞 조회는 새 조회의 목록을 덮지 않고, 주기 조회는 끝나지 않은 조회 위에 쌓이지 않는다', async () => {
    const first = pending.shift();
    assert.deepEqual(first.args, { view: 'slowEvents', sourceName: 'quvi', limit: 200 }, '처음 조회는 quvi 의 최근 200건의 지연 신호');
    respond(first, [line('SLOW QUERY', 1)]);
    await settle();
    assert.equal(doc.getElementById('slowCount').textContent, '1');

    const auto = doc.getElementById('slowAuto');
    auto.checked = true;
    await auto.dispatchEvent({ type: 'change' });

    tick(); await settle();
    assert.equal(pending.length, 1, '주기 조회가 하나 나간다');
    const stale = pending.shift();

    tick(); await settle();
    tick(); await settle();
    assert.equal(pending.length, 0, '앞 조회가 끝나기 전의 주기 조회는 건너뛴다');

    const kind = doc.getElementById('slowKind');
    kind.value = 'ERROR';
    await kind.dispatchEvent({ type: 'change' });
    await settle();
    assert.equal(pending.length, 1, '신호를 ERROR 로 옮기면 다시 받는다');
    const fresh = pending.shift();
    assert.deepEqual(fresh.args, { view: 'slowEvents', sourceName: 'quvi', limit: 200, kind: 'ERROR' });

    respond(fresh, [line('ERROR', 1), line('ERROR', 2)]);
    await settle();
    respond(stale, [line('SLOW QUERY', 1), line('SLOW QUERY', 2), line('SLOW QUERY', 3)]);
    await settle();
    assert.equal(doc.getElementById('slowCount').textContent, '2', '마지막에 보낸 조회의 ERROR 줄이 남는다');

    tick(); await settle();
    assert.equal(pending.length, 1, '마지막 조회가 끝나면 주기 조회가 다시 나간다');
    respond(pending.shift(), [line('ERROR', 3)]);
    await settle();
    assert.equal(doc.getElementById('slowCount').textContent, '1');
});

// 2026-12 ERROR 로 옮겼다가 응답 전에 되돌리면 "이벤트 없음"이 서고, 늦게 온 ERROR 줄이 지연 신호 목록으로 그려졌다(#13346).
// 받지 못한 목록은 비어 있다고 말하지 않는다.
const choose = async (id, value) => {
    const select = doc.getElementById(id);
    select.value = value;
    await select.dispatchEvent({ type: 'change' });
    await settle();
};
const emptyShown = () => !doc.getElementById('slowEmpty').hidden
    && doc.getElementById('slowEmptyText').textContent.includes('observability.slowLog.empty');
const reopen = async (events) => {
    frameHistory.replaceState(null, '', '/admin/trace/slow-log');
    SlowLog.open();
    await settle();
    respond(pending.shift(), events);
    await settle();
};

test('ERROR 응답 전에 지연 신호로 되돌리면 다시 받고, 늦게 온 ERROR 줄은 그리지 않는다', async () => {
    await reopen([line('SLOW QUERY', 1)]);
    await choose('slowKind', 'ERROR');
    const errors = pending.shift();
    await choose('slowKind', '');
    assert.equal(pending.length, 1, '되돌리면 지연 신호를 다시 받는다');
    const slow = pending.shift();
    assert.equal(slow.args.kind, undefined);
    assert.equal(emptyShown(), false, '응답 전에는 이벤트가 없다고 말하지 않는다');

    respond(errors, [line('ERROR', 1), line('ERROR', 2)]);
    await settle();
    assert.equal(doc.getElementById('slowTableWrap').hidden, true, '늦게 온 ERROR 줄은 그리지 않는다');

    await choose('slowSource', 'quvi');
    assert.equal(pending.length, 0, '가고 있는 조회가 있으면 더 보내지 않는다');
    assert.equal(emptyShown(), false);

    respond(slow, [line('SLOW QUERY', 1)]);
    await settle();
    assert.equal(doc.getElementById('slowCount').textContent, '1');
    assert.equal(doc.getElementById('slowTableWrap').hidden, false);
});

test('ERROR 조회가 실패한 뒤 지연 신호로 되돌리거나 다른 조건을 고르면 다시 받는다', async () => {
    await reopen([line('SLOW QUERY', 1)]);
    await choose('slowKind', 'ERROR');
    pending.shift().resolve(host.toolError('503'));
    await settle();
    await choose('slowKind', '');
    assert.equal(pending.length, 1, '되돌리면 다시 받는다');
    assert.equal(emptyShown(), false);

    pending.shift().resolve(host.toolError('503'));
    await settle();
    await choose('slowKind', 'SLOW QUERY');
    assert.equal(pending.length, 1, '받아 둔 목록이 없으면 신호 사이를 옮겨도 다시 받는다');
    assert.equal(emptyShown(), false);
    respond(pending.shift(), [line('SLOW QUERY', 1)]);
    await settle();
    assert.equal(doc.getElementById('slowCount').textContent, '1');
});
