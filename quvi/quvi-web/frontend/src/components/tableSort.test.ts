// Purpose: refactor-safety — the sort address value round-trips and the default sort is never written; sorting a whole list
// puts empty values last and keeps equal values in order; a page out of range sticks to the nearer end. Ported from web_quvi.
import { expect, test } from 'vitest';
import type { Sort } from './AdminTable';
import { formatSort, paginate, parseSort, sortRows } from './tableSort';

const DEFAULT: Sort = { col: 'created', dir: 'desc' };

test('the address value and the sort round-trip, and the default sort is empty', () => {
  expect(formatSort(DEFAULT, DEFAULT)).toBe('');
  expect(formatSort({ col: 'created', dir: 'asc' }, DEFAULT)).toBe('created,asc');
  expect(formatSort({ col: 'name', dir: 'desc' }, DEFAULT)).toBe('name,desc');
  const s: Sort = { col: 'name', dir: 'desc' };
  expect(parseSort(formatSort(s, DEFAULT), { defaultSort: DEFAULT })).toEqual(s);
  expect(parseSort('', { defaultSort: DEFAULT })).toEqual(DEFAULT);
});

test('an unknown column falls back to the default sort, an unknown direction to asc', () => {
  const columns = ['name', 'created'];
  expect(parseSort('nope,asc', { columns, defaultSort: DEFAULT })).toEqual(DEFAULT);
  expect(parseSort('name,sideways', { columns, defaultSort: DEFAULT })).toEqual({ col: 'name', dir: 'asc' });
  expect(parseSort('name', { columns, defaultSort: DEFAULT })).toEqual({ col: 'name', dir: 'asc' });
  expect(parseSort(',desc', { columns, defaultSort: DEFAULT })).toEqual(DEFAULT);
});

test('empty values go last whichever the direction and equal values keep their order', () => {
  const rows = [{ id: 1, n: 3 }, { id: 2, n: null }, { id: 3, n: 1 }, { id: 4, n: 3 }, { id: 5, n: undefined }, { id: 6, n: '' }];
  expect(sortRows(rows, { col: 'n', dir: 'asc' }).map((r) => r.id)).toEqual([3, 1, 4, 2, 5, 6]);
  expect(sortRows(rows, { col: 'n', dir: 'desc' }).map((r) => r.id)).toEqual([1, 4, 3, 2, 5, 6]);
  expect(rows.map((r) => r.id)).toEqual([1, 2, 3, 4, 5, 6]);
});

test('text reads digits as numbers and ignores case; dates and numbers compare by size', () => {
  const names = [{ v: 'item10' }, { v: 'Item2' }, { v: 'item1' }];
  expect(sortRows(names, { col: 'v', dir: 'asc' }, {}, { lang: 'en' }).map((r) => r.v)).toEqual(['item1', 'Item2', 'item10']);
  const dates = [{ at: '2026-03-01T00:00:00Z' }, { at: '2025-12-31T23:59:59Z' }, { at: null }];
  const by = { at: (r: { at: string | null }) => (r.at ? new Date(r.at) : null) };
  expect(sortRows(dates, { col: 'at', dir: 'desc' }, by).map((r) => r.at))
    .toEqual(['2026-03-01T00:00:00Z', '2025-12-31T23:59:59Z', null]);
  expect(sortRows([{ n: 10 }, { n: 9 }, { n: 100 }], { col: 'n', dir: 'asc' }).map((r) => r.n)).toEqual([9, 10, 100]);
});

test('a page out of range sticks to the end, and an empty list is one page', () => {
  const rows = Array.from({ length: 45 }, (_, i) => i);
  expect(paginate(rows, 1, 20).rows).toEqual(rows.slice(0, 20));
  expect(paginate(rows, 9, 20).page).toBe(3);
  expect(paginate(rows, 3, 20).rows.length).toBe(5);
  expect(paginate(rows, 0, 20).page).toBe(1);
  expect(paginate([], 4, 20)).toEqual({ rows: [], page: 1, pages: 1, total: 0 });
});
