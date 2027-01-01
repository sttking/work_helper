// Purpose: invariant — 답의 마지막 성공 항목은 행이 나온 성공 항목 중 마지막이고, 그런 항목이 없으면 성공 항목 중 마지막이다. 실패한
// 시도는 고르지 않는다. 카드의 표와 「이렇게 이해했어요」 줄이 이 한 판정을 함께 쓴다 — 갈라지면 줄이 다른 항목의 조회 기준을 말한다.
// 문장(sql)이 실리지 않은 항목(SQL 하한선 아래 사람의 화면)도 답의 항목이다 — web_quvi 의 「문장 없는 항목」 경우는 quring에 없다.
import { expect, test } from 'vitest';
import type { TableHead } from '../types';
import { lastSuccessItem } from './result-page';

const ok = (index: number, rowCount: number | undefined): TableHead => ({ sql: `SELECT ${index}`, columns: [{ name: 'c' }], rowCount });
const failed = (index: number): TableHead => ({ sql: `SELECT ${index}`, columns: [], error: 'boom' });

test('행이 나온 성공 항목이 뒤의 0행 성공 항목보다 앞선다', () => {
  const rows = ok(0, 12);
  expect(lastSuccessItem([rows, ok(1, 0), failed(2)])).toBe(rows);
});

test('행이 나온 성공 항목이 없으면 성공 항목 중 마지막이다', () => {
  const last = ok(1, 0);
  expect(lastSuccessItem([ok(0, 0), last, failed(2)])).toBe(last);
  const unknownRows = ok(3, undefined);
  expect(lastSuccessItem([ok(0, 0), unknownRows])).toBe(unknownRows);
});

test('성공이 없으면 고르지 않는다', () => {
  expect(lastSuccessItem([failed(0), failed(1)])).toBeNull();
  expect(lastSuccessItem([])).toBeNull();
});

test('문장이 실리지 않은 성공 항목(SQL 하한선 아래)도 답의 표다', () => {
  const withheld: TableHead = { columns: [{ name: 'c' }], rowCount: 5 };
  expect(lastSuccessItem([withheld])).toBe(withheld);
});
