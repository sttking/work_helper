import { currentLang } from '../i18n';
import type { Sort } from './AdminTable';

/**
 * Sorting and paging of a list the screen holds whole (web_quvi `table-sort.js`). The address value is `<column>,<asc|desc>`;
 * the list's one default sort is never written into the address. Sort first, then cut the page — the other way round mixes
 * rows only within a page.
 */

export interface SortSpec {
  columns?: string[];
  defaultSort: Sort;
}

/** An unknown column falls back to the default; an unknown direction is `asc`. */
export function parseSort(value: string | null | undefined, { columns, defaultSort }: SortSpec): Sort {
  const fallback = { ...defaultSort };
  if (!value) return fallback;
  const [col, dir] = String(value).split(',').map((s) => s.trim());
  if (!col || (columns && !columns.includes(col))) return fallback;
  return { col, dir: dir === 'desc' ? 'desc' : 'asc' };
}

/** `''` for the default sort. */
export function formatSort(sort: Sort | null | undefined, defaultSort?: Sort): string {
  if (!sort || !sort.col) return '';
  if (defaultSort && sort.col === defaultSort.col && sort.dir === defaultSort.dir) return '';
  return `${sort.col},${sort.dir === 'desc' ? 'desc' : 'asc'}`;
}

type Rank = string | number | null;

function rank(v: unknown): Rank {
  if (v === null || v === undefined || v === '' || (typeof v === 'number' && Number.isNaN(v))) return null;
  if (v instanceof Date) return Number.isNaN(v.getTime()) ? null : v.getTime();
  if (typeof v === 'boolean') return v ? 1 : 0;
  return typeof v === 'number' ? v : String(v);
}

export type Accessors<T> = Record<string, (row: T) => unknown>;

/**
 * A sorted copy. Numbers and dates compare by size, the rest by the screen language's collator (digits as numbers, case
 * ignored). An empty value goes last whichever the direction, and equal values keep their order.
 */
export function sortRows<T>(rows: readonly T[], sort: Sort | null | undefined, accessors: Accessors<T> = {},
  { lang }: { lang?: string } = {}): T[] {
  const list = Array.from(rows);
  if (!sort || !sort.col) return list;
  const get = accessors[sort.col] ?? ((r: T) => (r == null ? null : (r as Record<string, unknown>)[sort.col]));
  const collator = new Intl.Collator(lang ?? currentLang(), { numeric: true, sensitivity: 'base' });
  const sign = sort.dir === 'desc' ? -1 : 1;
  const keyed = list.map((row, i) => ({ row, i, v: rank(get(row)) }));
  keyed.sort((a, b) => {
    if (a.v === null || b.v === null) {
      if (a.v === b.v) return a.i - b.i;
      return a.v === null ? 1 : -1;
    }
    const c = typeof a.v === 'number' && typeof b.v === 'number' ? a.v - b.v : collator.compare(String(a.v), String(b.v));
    return c !== 0 ? sign * c : a.i - b.i;
  });
  return keyed.map((k) => k.row);
}

/** One page, 1-based; a page out of range sticks to the nearer end, and an empty list is page 1 of 1. */
export function paginate<T>(rows: readonly T[], page: number, size: number) {
  const pages = Math.max(1, Math.ceil(rows.length / size));
  const p = Math.min(Math.max(1, page || 1), pages);
  return { rows: rows.slice((p - 1) * size, p * size), page: p, pages, total: rows.length };
}
