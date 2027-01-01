// Purpose: invariant — 답의 결과 표는 숫자 컬럼에 천 단위 쉼표를 보이고, 받은 값의 자릿수는 그대로 둔다(이름이 연도로 끝나는 칸은
// integer 로 와도 쉼표 없이 — '2026').
import { expect, test } from 'vitest';
import { groupDigits } from './DbGrid';
import { toGridResult } from './result-page';

test('정수·음수·소수에 쉼표를 끼우고 소수 자리는 건드리지 않는다', () => {
  expect(groupDigits('128734500000')).toBe('128,734,500,000');
  expect(groupDigits('-1523044')).toBe('-1,523,044');
  expect(groupDigits('1234567.891234')).toBe('1,234,567.891234');
  expect(groupDigits('999')).toBe('999');
});

test('Number 로 바꾸면 자릿수를 잃는 큰 값도 받은 자리 그대로다', () => {
  expect(groupDigits('12345678901234567890')).toBe('12,345,678,901,234,567,890');
});

test('숫자 모양이 아닌 값은 그대로 둔다', () => {
  expect(groupDigits('1.5E10')).toBe('1.5E10');
  expect(groupDigits('202607A')).toBe('202607A');
});

test('답의 결과는 integer·number 컬럼만 쉼표 표시가 켜진다', () => {
  const { columns } = toGridResult([
    { column: 'sale_ym', label: '월', type: 'varchar' },
    { column: 'total', label: '매출합계', type: 'number' },
    { column: 'cnt', label: '판매건수', type: 'INTEGER' },
    { column: 'note', label: '비고' },
  ], []);
  expect(columns.map((c) => c.groupDigits)).toEqual([false, true, true, false]);
});

test('integer 로 온 연도 칸은 쉼표를 찍지 않고 이름이 연도로 끝나지 않는 양 칸은 찍는다', () => {
  const { columns } = toGridResult([
    { column: 'bsns_year', label: '사업연도', type: 'integer' },
    { column: 'fiscal_year', type: 'integer' },
    { column: 'cnt', label: '기업 수', type: 'integer' },
    { column: 'yearly_sales', label: '연도별 매출', type: 'number' },
  ], []);
  expect(columns.map((c) => c.groupDigits)).toEqual([false, false, true, true]);
  expect(columns.map((c) => c.numeric)).toEqual([true, true, true, true]);
});

test('내부 행 식별자(__note_*) 칸은 그리드에 서지 않고 행에서도 빠진다', () => {
  const grid = toGridResult([{ column: '__note_id' }, { column: 'region', label: 'Region' }], [['n1', 'North']]);
  expect(grid.columns.map((c) => c.name)).toEqual(['Region']);
  expect(grid.rows).toEqual([['North']]);
});
