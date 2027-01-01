// Purpose: invariant — Slow Log 은 trace 칸의 첫 괄호만 읽으므로 한 요청의 요청 신호와 쿼리 신호를 스레드 이름 + 시각으로
// 잇는다. 요청 신호의 구간은 [찍힌 시각 − 소요시간, 찍힌 시각] 이고, 다른 신호에서는 그것을 감싸는 요청 신호를 찾는다.
// Rule: OBS-C4
// web_quvi 의 같은 시험 — 받아 둔 목록 안에서 잇는 규칙이라 앱에서도 그대로다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { relatedOf, toMillis } from '../admin/observability/slow-related.js';

// 10:00:03.000 에 끝난 3초짜리 요청 — 구간은 10:00:00.000 ~ 10:00:03.000.
const REQUEST = { kind: 'SLOW REQUEST', source: 'quvi', thread: 'http-nio-1', time: '2026-11-25 10:00:03.000', elapsedMs: 3000 };
const INSIDE = { kind: 'SLOW QUERY', source: 'quvi', thread: 'http-nio-1', time: '2026-11-25 10:00:01.500', elapsedMs: 1200 };
const AT_START = { kind: 'SLOW ACQUIRE', source: 'quvi', thread: 'http-nio-1', time: '2026-11-25 10:00:00.000', elapsedMs: 900 };
const OTHER_THREAD = { kind: 'SLOW QUERY', source: 'quvi', thread: 'http-nio-2', time: '2026-11-25 10:00:01.500', elapsedMs: 1200 };
const OTHER_SOURCE = { kind: 'SLOW QUERY', source: 'web_quvi', thread: 'http-nio-1', time: '2026-11-25 10:00:01.500', elapsedMs: 1200 };
const BEFORE = { kind: 'SLOW QUERY', source: 'quvi', thread: 'http-nio-1', time: '2026-11-25 09:59:59.999', elapsedMs: 1200 };
const AFTER = { kind: 'SLOW QUERY', source: 'quvi', thread: 'http-nio-1', time: '2026-11-25 10:00:03.001', elapsedMs: 1200 };
const OTHER_REQUEST = { kind: 'SLOW REQUEST', source: 'quvi', thread: 'http-nio-1', time: '2026-11-25 10:00:02.800', elapsedMs: 500 };

const EVENTS = [REQUEST, INSIDE, AT_START, OTHER_THREAD, OTHER_SOURCE, BEFORE, AFTER, OTHER_REQUEST];

test('요청 신호에는 같은 소스·같은 스레드에서 그 구간 안에 찍힌 다른 신호만 잇는다', () => {
    assert.deepEqual(relatedOf(REQUEST, EVENTS), [INSIDE, AT_START]);
});

test('다른 신호에서는 그것을 감싸는 요청 신호를 찾는다', () => {
    assert.deepEqual(relatedOf(INSIDE, EVENTS), [REQUEST]);
    assert.deepEqual(relatedOf(AT_START, EVENTS), [REQUEST]);
    assert.deepEqual(relatedOf(OTHER_THREAD, EVENTS), []);
    assert.deepEqual(relatedOf(OTHER_SOURCE, EVENTS), []);
    assert.deepEqual(relatedOf(BEFORE, EVENTS), []);
    assert.deepEqual(relatedOf(AFTER, EVENTS), []);
});

test('시각을 읽을 수 없거나 스레드가 없으면 잇지 않는다', () => {
    assert.equal(toMillis('2026-11-25T10:00:03.000Z'), null);
    assert.equal(toMillis(undefined), null);
    assert.deepEqual(relatedOf({ ...REQUEST, time: '25/11/2026 10:00:03' }, EVENTS), []);
    assert.deepEqual(relatedOf({ ...REQUEST, time: null }, EVENTS), []);
    assert.deepEqual(relatedOf({ ...REQUEST, thread: '' }, EVENTS), []);
    // 시각이 깨진 다른 줄은 구간 안으로 세지 않는다.
    const garbled = { ...INSIDE, time: '10:00:01' };
    assert.deepEqual(relatedOf(REQUEST, [REQUEST, garbled]), []);
});
