// Purpose: invariant — web_quvi eval-time-labels 이식(Eval Runs·Eval Run 의 몫 — Eval Case 머리의 답 시간은 그 화면과 함께 온다).
// 시간 숫자는 무엇을 잰 것인지 글로 이름을 달고(전체 · 답), 같은 값은 어디서나 같은 자릿수로 선다. 머리 칸의 i 자리는
// eval-run-markup 이 잰다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
await import('../admin/shared/escape.js');
await import('../admin/shared/dom-utils.js');
const { duration, timeLabel } = await import('../admin/eval/eval-run-format.js');

test('1분 미만의 전체 시간은 소수 한 자리로 적어 행의 답 시간과 자릿수가 같다', () => {
    assert.equal(duration('2026-12-01T09:30:12', '2026-12-01T09:30:19', true), '7.0s');
    assert.equal(duration('2026-12-01T09:30:12', '2026-12-01T09:30:19'), '7s', '목록은 지금 자릿수 그대로다');
    assert.equal(duration('2026-12-01T09:30:00', '2026-12-01T09:31:05', true), '1m 5s');
});

test('이름표는 전체·답 둘이고 전체에만 설명이 붙을 수 있다', () => {
    assert.match(timeLabel('total'), /eval_run\.time\.label\.total/);
    assert.match(timeLabel('answer'), /eval_run\.time\.label\.answer/);
    assert.match(timeLabel('total', 'tip'), /data-tooltip="tip"/);
});
