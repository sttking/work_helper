// Purpose: invariant — Orchestrator 가 AskData 없이 직접 돌린 SQL 의 과정 탭은 답이 와도 남는다. 답에 그 SQL 의 항목이 서지 않아 이 탭이
// 유일한 자리이기 때문이다. 같은 turn 의 AskData 과정 탭은 항목으로 바뀌므로 걷히고, 남은 탭들은 한 turn 이 탭 상한에서 한 묶음으로 센다.
// web_quvi sql-tab-direct-steps.test.mjs 를 옮긴 것.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import { SqlTabs } from './db-sql-tabs';

const answerItem = (workflowId: string, index: number) => ({ workflowId, index, stored: false, question: 'q', sql: 'SELECT 1', primary: true });

beforeEach(() => SqlTabs.reset());

test('직접 돌린 SQL 의 과정 탭은 답이 와도 남고, AskData 의 과정 탭은 걷힌다', () => {
  SqlTabs.openStep({ sql: 'SELECT 1', workflowId: 'wf', question: '지난달 매출' });
  SqlTabs.openStep({ sql: 'SELECT 2', workflowId: 'wf', question: '지난달 매출', kept: true });

  SqlTabs.openItems({ workflowId: 'wf', items: [answerItem('delegated', 0)], activate: false });

  expect(SqlTabs.tabs.filter((t) => t.kind === 'step').map((t) => t.sql)).toEqual(['SELECT 2']);
});

test('답 항목이 하나도 없는 턴(ExecuteSql 만 쓴 답)에서도 직접 돌린 SQL 탭이 남는다', () => {
  SqlTabs.openStep({ sql: 'SELECT 1', workflowId: 'only', question: '취소 건수', kept: true });

  SqlTabs.openItems({ workflowId: 'only', items: [], activate: false });

  expect(SqlTabs.tabs.length).toBe(1);
  expect(SqlTabs.tabs[0].kept).toBe(true);
});

test('제목에 질문이 들어가 여러 turn 의 탭이 서로 구분되고 turn 안에서 번호가 이어진다', () => {
  SqlTabs.openStep({ sql: 'SELECT 1', workflowId: 'a', question: '지난달 매출', kept: true });
  SqlTabs.openStep({ sql: 'SELECT 2', workflowId: 'a', question: '지난달 매출', kept: true });
  SqlTabs.openStep({ sql: 'SELECT 3', workflowId: 'b', question: '취소 건수', kept: true });

  expect(SqlTabs.tabs.map((t) => t.title)).toEqual([
    'chat_db.dbSqlTabs.directSqlOf 지난달 매출 1',
    'chat_db.dbSqlTabs.directSqlOf 지난달 매출 2',
    'chat_db.dbSqlTabs.directSqlOf 취소 건수 1',
  ]);
});

test('한 turn 이 직접 돌린 SQL 여럿은 탭 상한에서 한 묶음으로 센다', () => {
  for (let i = 0; i < 5; i++) {
    SqlTabs.openStep({ sql: `SELECT ${i}`, workflowId: 'many', question: 'q', kept: true });
  }
  SqlTabs.openStep({ sql: 'SELECT 9', workflowId: 'other', question: 'q' });

  // 직접 돌린 다섯은 한 묶음, 일반 과정 탭은 따로 하나씩 — 모두 둘.
  expect(SqlTabs.capGroups().length).toBe(2);
});

test('고쳐서 돌린 탭도 손댄 탭이라 상한에서 마지막에 닫히고, 답이 와도 제자리 교체로 덮이지 않는다', () => {
  SqlTabs.openItems({ workflowId: 'edited', items: [answerItem('edited', 0)], activate: false });
  const ran = SqlTabs.tabs[0];
  ran.dirty = false;
  ran.sqlChanged = true; // 편집기에서 고쳐 Run 한 뒤의 표시 — 실행이 dirty 를 지운다

  SqlTabs.openItems({ workflowId: 'edited', items: [answerItem('edited', 0)], activate: false });
  expect(SqlTabs.tabs.length, '고쳐서 돌린 탭은 덮지 않고 새 탭이 선다').toBe(2);
  expect(SqlTabs.tabs[0]).toBe(ran);

  SqlTabs.tabs = [ran];
  for (let i = 0; i < 12; i++) {
    SqlTabs.openStep({ sql: `SELECT ${i}`, workflowId: `w${i}`, question: 'q' });
  }
  SqlTabs.activeId = SqlTabs.tabs[SqlTabs.tabs.length - 1].id;
  SqlTabs.enforceCap();

  expect(SqlTabs.tabs.includes(ran), '손대지 않은 묶음이 남아 있는 동안 고쳐서 돌린 탭은 닫히지 않는다').toBe(true);
});
