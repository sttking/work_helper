// Purpose: #4907 — 데이터 상자를 눌러 패널을 열면 머리 제목이 질문 전체다. 탭 라벨은 여럿이 한 줄에 서야 해서 앞부분만 싣지만,
// 머리 제목은 그 탭 하나의 것이라 자르지 않는다(폭이 모자랄 때만 CSS 가 줄인다).
// web_quvi sql-tab-heading-full-question.test.mjs 를 옮긴 것.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import { SqlTabs, type ItemSpec } from './db-sql-tabs';

const QUESTION = '지난달 지역별 매출을 전년 같은 달과 비교해서 증감률이 큰 순으로 보여줘';

function openItems(items: Partial<ItemSpec>[]) {
  SqlTabs.openItems({ workflowId: 'wf', items: items.map((i) => ({ index: null, stored: false, sql: '', ...i })), activate: false });
}

beforeEach(() => SqlTabs.reset());

test('답 항목 탭: 라벨은 앞부분만, 머리 제목은 질문 전체', () => {
  openItems([{ index: 0, question: QUESTION, sql: 'SELECT 1', primary: true }]);
  const tab = SqlTabs.tabs[0];

  expect(SqlTabs.titleOf(tab).endsWith('…')).toBe(true);
  expect(SqlTabs.titleOf(tab, { full: true })).toBe(QUESTION);
});

test('한 답의 항목이 여럿이면 머리 제목에도 답의 표인지 중간 조회인지 붙는다', () => {
  openItems([
    { index: 0, question: QUESTION, sql: 'SELECT 1', primary: true },
    { index: 1, question: QUESTION, sql: 'SELECT 2' },
  ]);

  expect(SqlTabs.titleOf(SqlTabs.tabs[0], { full: true })).toBe(`chat_db.dbSqlTabs.answerTable · ${QUESTION}`);
  expect(SqlTabs.titleOf(SqlTabs.tabs[1], { full: true })).toBe(`chat_db.dbSqlTabs.midQuery 1 · ${QUESTION}`);
});

test('탭 라벨은 갈림 말이 앞에 서고 답의 표 탭이 그 답의 맨 앞에 선다', () => {
  openItems([
    { index: 0, question: QUESTION, sql: 'SELECT 1' },
    { index: 1, question: QUESTION, sql: 'SELECT 2' },
    { index: 2, question: QUESTION, sql: 'SELECT 3', primary: true },
  ]);

  // 답의 표를 앞에 세우는 것은 탭 줄(rowOf)이다 — 나머지는 그 바로 뒤 한 칸으로 접힌다.
  const byIndex = (i: number) => SqlTabs.tabs.find((t) => t.index === i)!;
  expect(SqlTabs.rowOf(SqlTabs.tabs)).toEqual([{ tab: byIndex(2) }, { mids: [byIndex(0), byIndex(1)] }]);
  expect(SqlTabs.titleOf(byIndex(2)).startsWith('chat_db.dbSqlTabs.answerTable · ')).toBe(true);
  expect(SqlTabs.titleOf(byIndex(0)).startsWith('chat_db.dbSqlTabs.midQuery 1 · ')).toBe(true);
  expect(SqlTabs.titleOf(byIndex(1)).startsWith('chat_db.dbSqlTabs.midQuery 2 · ')).toBe(true);
});

test('성공한 항목이 없는 답은 탭 이름이 몇 번째인지로 남는다', () => {
  openItems([
    { index: 0, question: QUESTION, sql: 'SELECT 1' },
    { index: 1, question: QUESTION, sql: 'SELECT 2' },
  ]);

  expect(SqlTabs.titleOf(SqlTabs.tabs[1], { full: true })).toBe(`2/2 · ${QUESTION}`);
});

test('질문의 줄바꿈은 머리 제목에서 한 줄로 편다', () => {
  openItems([{ index: 0, question: '지난달 매출\n지역별로', sql: 'SELECT 1', primary: true }]);

  expect(SqlTabs.titleOf(SqlTabs.tabs[0], { full: true })).toBe('지난달 매출 지역별로');
});

test('직접 돌린 SQL 탭도 머리 제목에는 질문 전체가 선다', () => {
  SqlTabs.openStep({ sql: 'SELECT 1', workflowId: 'wf', question: QUESTION, kept: true });

  expect(SqlTabs.titleOf(SqlTabs.tabs[0], { full: true })).toBe(`chat_db.dbSqlTabs.directSqlOf ${QUESTION} 1`);
});

test('질문이 없는 탭은 머리 제목이 라벨과 같다', () => {
  SqlTabs.openStep({ sql: 'SELECT 1', workflowId: 'wf', question: '' });
  const tab = SqlTabs.tabs[0];

  expect(SqlTabs.titleOf(tab, { full: true })).toBe(SqlTabs.titleOf(tab));
});
