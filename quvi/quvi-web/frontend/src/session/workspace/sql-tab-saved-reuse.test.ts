// Purpose: invariant — 같은 저장물을 두 번 열면 이미 있는 자리를 쓴다. 답의 탭을 저장하면 그 탭이 저장물의 자리가 되지만
// 답의 묶음에 남으므로, 목록에서 고른 같은 저장물도 직접 연 데이터에 새 자리를 세우지 않고 그 탭으로 간다.
// Rule: CW-I8
// web_quvi sql-tab-saved-reuse.test.mjs 를 옮긴 것.
import { beforeEach, expect, test, vi } from 'vitest';

import { MANUAL_SET, SqlTabs, type ItemSpec } from './db-sql-tabs';
import { DbSqlPane } from './db-sql-pane';
import { ChatState } from './state';
import { Workspace } from './workspace';

const item = (workflowId: string, index: number): ItemSpec =>
  ({ workflowId, index, stored: false, question: 'q', sql: 'SELECT 1', primary: false });

beforeEach(() => {
  vi.restoreAllMocks();
  SqlTabs.reset();
  Workspace.reset();
  Workspace.opened = true;
  ChatState.currentSessionId = 'abc';
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => SqlTabs.active()?.sql ?? '');
});

test('답의 탭을 저장해 얻은 자리를 목록에서 다시 고르면 새 자리를 세우지 않고 그 탭으로 간다', () => {
  SqlTabs.openItems({ workflowId: 'w1', items: [item('w1', 0)], activate: false });
  const answerTab = SqlTabs.tabs[0];
  SqlTabs.activeId = answerTab.id;
  SqlTabs.adoptSaved(7, 'saved one');

  const found = SqlTabs.openSaved({ id: 7, name: 'saved one', sql: 'SELECT 1' });

  expect(found.id, '저장으로 주인이 바뀐 답의 탭이 그 저장물의 자리다').toBe(answerTab.id);
  expect(SqlTabs.tabs.length, '같은 저장물의 두 번째 자리가 생기지 않는다').toBe(1);
  expect(SqlTabs.activeId).toBe(answerTab.id);
  expect(SqlTabs.currentSet, '자리가 있는 묶음으로 옮겨 간다').not.toBe(MANUAL_SET);
});

test('자리가 어디에도 없는 저장물은 직접 연 데이터에 새 자리로 선다', () => {
  const tab = SqlTabs.openSaved({ id: 9, name: 'other', sql: 'SELECT 2' });

  expect(tab.set).toBe(MANUAL_SET);
  expect(SqlTabs.tabs.length).toBe(1);
});
