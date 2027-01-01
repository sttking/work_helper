// Purpose: invariant — 조회 기준 표는 실행한 SQL 과 뜻이 다르지 않다: "조건 없음 — 전체 행" 은 부분 조건이 없고 쿼리를 다 보인 표에서만
// 말한다. `SELECT COUNT(*) FROM (SELECT DISTINCT cust FROM orders WHERE status = 'X')` 은 조건 칸이 비지만 그 status 의 행만 읽는다.
// Rule: QB-I1
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import en from '../../i18n/en.json';
import type { Breakdown } from './breakdown';
import { QueryBreakdownPane } from './QueryBreakdown';

afterEach(cleanup);

const messages = en as unknown as Record<string, string>;
const ALL_ROWS = messages['chat_db.qb.noFilters'];
const PARTIAL = messages['chat_db.qb.noFilters.partial'];
const SCOPED = messages['chat_db.qb.noFilters.scoped'];

const count: Breakdown = { metrics: [{ name: '*' }] };
const scoped: Breakdown = { ...count, scoped_filters: [{ column: 'status', op: 'EQ', literals: ['X'], scope: 'sampled' }] };

/** 표마다 빈 조건 칸이 하는 말. */
function emptyFilters(breakdown: Breakdown): (string | null)[] {
  const { container } = render(<QueryBreakdownPane breakdown={breakdown} sqlShown />);
  return [...container.querySelectorAll('.qb-muted')].map((n) => n.textContent);
}

test('쿼리를 다 보인 표는 전체 행이라고 말한다', () => {
  expect(emptyFilters({ ...count, partial: false })).toEqual([ALL_ROWS]);
});

test('부분 조건이 있으면 전체 행이라 하지 않고 부분 조건을 가리킨다', () => {
  expect(emptyFilters({ ...scoped, partial: true })).toEqual([SCOPED]);
});

test('부분 조건 없이 일부만 보인 표도 전체 행이라 하지 않는다', () => {
  expect(emptyFilters({ ...count, partial: true })).toEqual([PARTIAL]);
});

test('합친 쿼리의 갈래도 전체 행이라 하지 않는다', () => {
  const set_operation = { op: 'UNION', all: true, branches: [scoped, count], order_by: [], limit: null };
  expect(emptyFilters({ ...scoped, partial: true, set_operation })).toEqual([SCOPED, PARTIAL]);
});
