// Purpose: incident — 2026-12-06 (#9270 UX-1206-39) 목록에서 Saved SQL 을 지워도 그것을 연 탭이 같은 이름으로 탭 줄에 남아, 지운 것이
// 아직 있는 것처럼 보였다. 지운 저장물의 탭은 이름을 떼고 지운 것이라 적힌 손으로 연 질의가 되며, 문장·결과는 그대로 남는다.
// web_quvi sql-tab-deleted-saved.test.mjs 를 옮긴 것.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import { SqlTabs } from './db-sql-tabs';
import { DbSqlPane } from './db-sql-pane';
import { ChatState } from './state';
import { Workspace } from './workspace';

beforeEach(() => {
  vi.restoreAllMocks();
  SqlTabs.reset();
  Workspace.reset();
  Workspace.opened = true;
  ChatState.currentSessionId = 'abc';
  DbSqlPane.hidden = false;
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => SqlTabs.active()?.sql ?? '');
});

test('지운 저장물의 탭은 그 이름을 놓고 지운 것이라 적힌 손으로 연 질의가 된다 — 다른 저장물의 탭은 그대로다', () => {
  const deleted = SqlTabs.openSaved({ id: 7, name: 'monthly sales', sql: 'SELECT 1' });
  const other = SqlTabs.openSaved({ id: 8, name: 'kept one', sql: 'SELECT 2' });

  SqlTabs.savedDeleted(7);

  expect(SqlTabs.tabs.length, '탭은 닫히지 않는다 — 문장은 이제 그 탭에만 있다').toBe(2);
  expect(deleted.title).toBe('chat_db.dbSqlTabs.deletedSaved');
  expect(SqlTabs.titleOf(deleted, { full: true }), '패널 머리에도 지운 이름이 서지 않는다').not.toContain('monthly sales');
  expect(deleted.tooltip, '무엇을 지웠는지는 툴팁이 말한다').toContain('monthly sales');
  expect(deleted.owner.kind, '목록의 선택 표시가 이 탭을 따라오지 않는다').not.toBe('saved');
  expect(deleted.sql).toBe('SELECT 1');
  expect(SqlTabs.touched(deleted), '어디에도 저장되지 않은 문장이라 닫기 전에 묻는다').toBe(true);

  expect(other.title).toBe('kept one');
  expect(other.owner).toEqual({ kind: 'saved', id: 8 });
});

test('답의 탭을 저장해 얻은 자리는 저장물을 지워도 답의 묶음에 결과째 남는다', () => {
  SqlTabs.openItems({
    workflowId: 'w1',
    items: [{ workflowId: 'w1', index: 0, stored: false, question: 'q', sql: 'SELECT 1', result: { columns: [], rows: [[1]] },
      primary: false }],
    activate: false,
  });
  const answerTab = SqlTabs.tabs[0];
  SqlTabs.activeId = answerTab.id;
  SqlTabs.adoptSaved(9, 'from answer');

  SqlTabs.savedDeleted(9);

  expect(SqlTabs.tabs.length).toBe(1);
  expect(answerTab.set).toBe('turn:w1');
  expect(answerTab.result).toEqual({ columns: [], rows: [[1]] });
  expect(answerTab.title).toBe('chat_db.dbSqlTabs.deletedSaved');
});
