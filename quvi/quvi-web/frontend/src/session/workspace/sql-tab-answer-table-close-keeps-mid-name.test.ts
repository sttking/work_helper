// Purpose: incident — 2026-12-11 (#9993 UX-1211-28), 두 단계 답의 데이터 패널에서 답의 표 탭을 닫으면 남은 중간 조회의 탭과 패널
// 머리가 「중간 조회 1」 이름을 잃고 질문 글로 바뀌어 그 질문의 답의 표처럼 읽혔다. 답의 표를 닫아도 남은 것은 「중간 조회 n」 이다.
// web_quvi sql-tab-answer-table-close-keeps-mid-name.test.mjs 를 옮긴 것.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));
vi.mock('../../components/ConfirmDialog', () => ({ confirmDialog: vi.fn(async () => true) }));

import { SqlTabs } from './db-sql-tabs';

const QUESTION = '연도별 거래 건수를 최근 3개 연도만 보여줘';

beforeEach(() => SqlTabs.reset());

test('답의 표를 닫아도 남은 중간 조회는 질문이 아니라 중간 조회로 선다', async () => {
  SqlTabs.openItems({
    workflowId: 'wf',
    items: [
      { index: 0, stored: false, sql: 'SELECT 1', question: QUESTION },
      { index: 1, stored: false, sql: 'SELECT 2', question: QUESTION, primary: true, rows: 5 },
    ],
    activate: false,
  });
  const [mid, primary] = SqlTabs.tabs;

  await SqlTabs.closeAll([primary.id]);

  expect(SqlTabs.tabs).toEqual([mid]);
  expect(SqlTabs.labelOf(mid, { row: true })).toBe('chat_db.dbSqlTabs.midQuery 1');
  expect(SqlTabs.labelOf(mid, { full: true })).toBe('chat_db.dbSqlTabs.midQuery 1');
});

test('항목이 하나뿐인 답의 표는 지금처럼 질문으로 선다', () => {
  SqlTabs.openItems({
    workflowId: 'wf',
    items: [{ index: 0, stored: false, sql: 'SELECT 1', question: QUESTION, primary: true, rows: 5 }],
    activate: false,
  });

  expect(SqlTabs.roleOf(SqlTabs.tabs[0])).toBeNull();
});
