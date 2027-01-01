// Purpose: incident — 2026-12-11 코드 리뷰(#9993): 데이터 표의 숫자 칸 폭을 canvas 의 비례 숫자 폭으로 재서, 숫자 칸이 실제로 그리는
// tabular 숫자보다 좁게 잡혀 가장 큰 값(일곱 자리)의 끝자리가 말줄임에 잘렸다.
import { expect, test } from 'vitest';
import { textWidth } from './DbGrid';

// 비례 숫자 글꼴 — '1' 이 다른 숫자보다 좁다. 쉼표는 3px.
const ctx = { measureText: (text: string) => ({ width: [...text].reduce((w, ch) => w + (ch === '1' ? 5 : ch === ',' ? 3 : 8), 0) }) };

test('숫자 칸의 숫자 글자는 모두 tabular 숫자 폭으로 잰다', () => {
  expect(textWidth(ctx, '1,111,111', 9)).toBe(7 * 9 + 2 * 3);
});

test('비례 폭으로 잰 값보다 좁게 잡지 않는다', () => {
  expect(textWidth(ctx, '1,111,111', 9)).toBeGreaterThan(ctx.measureText('1,111,111').width);
});

test('숫자 폭이 없으면(숫자 칸이 아니면) 글자 그대로 잰다', () => {
  expect(textWidth(ctx, 'orders_2026', 0)).toBe(ctx.measureText('orders_2026').width);
});
