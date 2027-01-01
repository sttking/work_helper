// Purpose: invariant — 답의 표가 있는 답의 탭 줄에는 답의 표 한 탭이 앞에 서고, 나머지 항목(중간 조회)은 그 뒤 한 칸으로
// 접힌다. 같은 질문으로 시작하는 탭이 줄지어 서면 어느 것이 답의 표인지 이름으로 가려지지 않는다.
// web_quvi sql-tab-answer-table-first.test.mjs 를 옮긴 것.
import { beforeEach, expect, test, vi } from 'vitest';

// web_quvi 시험의 I18n 처럼 키와 인자를 이어 돌려준다 — 어느 문구 키에 어느 값이 실렸는지를 본다.
vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import { SqlTabs, type ItemSpec } from './db-sql-tabs';

const QUESTION = '연도별 거래 건수를 최근 3개 연도만 보여줘';

function openAnswer(items: Partial<ItemSpec>[]) {
  SqlTabs.tabs = [];
  SqlTabs.openItems({
    workflowId: 'wf',
    items: items.map((i) => ({ index: null, stored: false, sql: '', question: QUESTION, ...i })),
    activate: false,
  });
  return SqlTabs.tabs;
}

beforeEach(() => SqlTabs.reset());

test('답의 표가 앞에 서고 나머지 항목은 그 바로 뒤 한 칸으로 접힌다', () => {
  const [first, second, primary] = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2' },
    { index: 2, sql: 'SELECT 3', primary: true },
  ]);

  expect(SqlTabs.rowOf(SqlTabs.tabs)).toEqual([{ tab: primary }, { mids: [first, second] }]);
});

test('줄과 패널 머리에는 질문 없이 답의 표·중간 조회가 서고, 답의 표 탭에는 행 수가 붙는다', () => {
  const [mid, primary] = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2', primary: true, rows: 1234 },
  ]);

  expect(SqlTabs.labelOf(primary, { row: true })).toBe(`chat_db.dbSqlTabs.answerTableRows ${(1234).toLocaleString()}`);
  expect(SqlTabs.labelOf(primary, { full: true })).toBe('chat_db.dbSqlTabs.answerTable');
  expect(SqlTabs.labelOf(mid, { full: true })).toBe('chat_db.dbSqlTabs.midQuery 1');
  expect(primary.tooltip).toBe(QUESTION);
});

test('소스가 앞 행만 준 답의 표는 받은 행 수를 전체로 말하지 않는다', () => {
  const [, primary] = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2', primary: true, rows: 1000, more: true },
  ]);

  expect(SqlTabs.labelOf(primary, { row: true })).toBe(`chat_db.dbSqlTabs.answerTableRowsMore ${(1000).toLocaleString()}`);
});

test('소스가 앞 행만 준 답의 표를 다시 돌리면 탭 이름에 「이상」이 남지 않는다', () => {
  const [, primary] = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2', primary: true, rows: 1000, more: true },
  ]);

  SqlTabs.loadOutcome(primary, 'SELECT 2 WHERE 1 = 1', { result: { columns: [], rows: [[1], [2]] } });

  expect(SqlTabs.labelOf(primary, { row: true })).not.toMatch(/answerTableRowsMore/);
});

test('행 수를 모르는 답의 표는 이름만 선다', () => {
  const [, primary] = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2', primary: true },
  ]);

  expect(SqlTabs.labelOf(primary, { row: true })).toBe('chat_db.dbSqlTabs.answerTable');
});

test('성공한 항목이 없는 답은 접지 않고 탭마다 몇 번째인지로 선다', () => {
  const tabs = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2' },
  ]);

  expect(SqlTabs.rowOf(tabs)).toEqual(tabs.map((tab) => ({ tab })));
  expect(SqlTabs.labelOf(tabs[1])).toBe(`2/2 · ${SqlTabs.tabs[1].title}`);
});

test('항목이 답의 표 하나뿐이면 접을 칸이 없고 이름은 질문이다', () => {
  const [primary] = openAnswer([{ index: 0, sql: 'SELECT 1', primary: true, rows: 3 }]);

  expect(SqlTabs.rowOf(SqlTabs.tabs)).toEqual([{ tab: primary }]);
  expect(SqlTabs.labelOf(primary, { row: true })).toBe(QUESTION);
});

test('문장을 고쳐 다시 돌린 답의 표 탭의 행 수는 다시 돌린 결과의 것이다', () => {
  const [, primary] = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2', primary: true, rows: 12345 },
  ]);

  SqlTabs.loadOutcome(primary, 'SELECT 2 WHERE 1 = 1', { result: { columns: [], rows: [[1], [2]] } });

  expect(SqlTabs.labelOf(primary, { row: true })).toBe(`chat_db.dbSqlTabs.answerTableRows ${(2).toLocaleString()}`);
});

test('다시 돌린 결과가 상한에 걸려 잘렸거나 실패했으면 답의 표 탭에 행 수가 붙지 않는다', () => {
  const [, primary] = openAnswer([
    { index: 0, sql: 'SELECT 1' },
    { index: 1, sql: 'SELECT 2', primary: true, rows: 12345 },
  ]);

  SqlTabs.loadOutcome(primary, 'SELECT 2 WHERE 1 = 1', { result: { columns: [], rows: [[1]], truncated: true } });
  expect(SqlTabs.labelOf(primary, { row: true })).toBe('chat_db.dbSqlTabs.answerTable');

  primary.rows = 12345;
  SqlTabs.loadOutcome(primary, 'SELECT 2 WHERE x', { error: 'syntax error' });
  expect(SqlTabs.labelOf(primary, { row: true })).toBe('chat_db.dbSqlTabs.answerTable');
});
