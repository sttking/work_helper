// Purpose: invariant — 저장 창의 이름 초안: 답 탭과 Orchestrator 가 직접 돌린 SQL 의 탭은 그 턴의 질문 그대로를(한 줄로, 이름 길이로
// 잘라) 받고, 서버에 초안을 묻지 않는다. AskData 의 과정 탭과 손으로 연 탭에는 초안이 없다.
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { NamePrompt } from './name-prompt';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';

// 창이 받은 초안을 잡는다 — 취소(null)로 닫아 저장은 일어나지 않는다.
let drafted: Promise<string> | null | undefined;
const fetched = vi.fn();

beforeEach(() => {
  SqlTabs.reset();
  ChatState.currentSessionId = 's1';
  drafted = undefined;
  fetched.mockReset();
  vi.stubGlobal('fetch', fetched);
  vi.spyOn(NamePrompt, 'show').mockImplementation(async (_message, opts) => {
    drafted = opts.suggest;
    return null;
  });
  vi.spyOn(DbSqlPane, 'readSql').mockReturnValue('SELECT 1');
});

afterEach(() => {
  vi.unstubAllGlobals();
});

function activate(tab: { id: number } | null): void {
  SqlTabs.activeId = tab!.id;
}

test('직접 돌린 SQL 의 탭은 그 턴의 질문 그대로가 초안이고 서버에 묻지 않는다', async () => {
  activate(SqlTabs.openStep({ sql: 'SELECT 2', workflowId: 'wf', question: '그  다음달은?', kept: true }));

  await SidebarSavedSql.saveCurrent();

  expect(await drafted).toBe('그 다음달은?');
  expect(fetched).not.toHaveBeenCalled();
});

test('초안은 이름이 받는 길이로 잘린다', async () => {
  activate(SqlTabs.openStep({ sql: 'SELECT 2', workflowId: 'wf', question: '가'.repeat(120), kept: true }));

  await SidebarSavedSql.saveCurrent();

  expect(await drafted).toBe('가'.repeat(80));
});

test('답 탭은 그 답의 질문이 초안이고 AskData 의 과정 탭에는 초안이 없다', async () => {
  SqlTabs.openItems({ workflowId: 'wf', items: [{ workflowId: 'wf', index: 0, stored: false, question: '지난달  매출', sql: 'SELECT 1', primary: true }],
    activate: false });
  activate(SqlTabs.tabs.find((t) => t.kind === 'answer') ?? null);

  await SidebarSavedSql.saveCurrent();
  expect(await drafted).toBe('지난달 매출');

  activate(SqlTabs.openStep({ sql: 'SELECT 3', workflowId: 'wf', question: '지난달 매출' }));
  await SidebarSavedSql.saveCurrent();
  expect(await drafted).toBe('');
});
