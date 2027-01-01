// Purpose: incident — 2026-12-27 (#12694 UX-1227-19·23), 지난 답의 표를 다시 받지 못하면 탭은 행 수를 말하는데 결과 자리에는 서버의 영어
// 문장(no such table)만 서서, 자료가 없어진 것인지 다시 실행하면 되는지 알 수 없었다. 그 자리에는 까닭과 [다시 실행]이 서고, 탭은 지금
// 볼 수 없는 표의 행 수를 말하지 않는다.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { afterEach, beforeEach, expect, onTestFinished, test, vi } from 'vitest';

vi.mock('../../settings/api', async (original) => ({ ...await original<object>(), saveSettings: vi.fn(async () => ({})) }));

import ko from '../../i18n/ko.json';
import { saveSettings } from '../../settings/api';
import { TableError } from '../api';
import { DbSqlPane, type QueryResult } from './db-sql-pane';
import { SqlTabs, type ItemSpec } from './db-sql-tabs';
import { DbTableView } from './db-table-view';
import { ChatState } from './state';
import { WorkspacePanel } from './WorkspacePanel';
import { SURFACE_SQL, Workspace } from './workspace';

const notFound = new TableError('table.notFound', 'no such table');

async function openUnread(error: Error, item: Partial<ItemSpec> = {}) {
  SqlTabs.openItems({
    workflowId: 'wf',
    items: [
      { workflowId: 'wf', index: 0, stored: false, question: 'q', sql: 'SELECT 0' },
      { workflowId: 'wf', index: 1, stored: false, question: 'q', sql: 'SELECT 1', primary: true, rows: 3,
        fetchPage: () => Promise.reject(error), ...item },
    ],
    activate: false,
  });
  const tab = SqlTabs.tabs.find((t) => t.primary)!;
  SqlTabs.activeId = tab.id;
  Workspace.applySurface(SURFACE_SQL);
  SqlTabs.currentSet = tab.set;
  SqlTabs.writeEditor(tab);
  render(<WorkspacePanel />);
  await act(() => SqlTabs.loadFirstRows(tab));
  return tab;
}

const body = () => screen.getByTestId('db-view-body').textContent;
const tabLabel = () => document.querySelector('.db-sql-tab.active .db-sql-tab-label')!.textContent;

beforeEach(() => {
  document.documentElement.lang = 'ko';
  SqlTabs.reset();
  DbSqlPane.reset();
  DbSqlPane.hidden = false;
  ChatState.answerSqlFolded = false;
  vi.mocked(saveSettings).mockClear();
  // 시험 환경에는 Monaco 가 없다 — 맨 칸이 편집기다.
  vi.spyOn(DbSqlPane, 'ensureEditor').mockImplementation(() => {});
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  SqlTabs.reset();
  DbSqlPane.reset();
  DbTableView.showQueryPlaceholder('');
  document.documentElement.lang = '';
});

test('다시 받지 못한 표의 자리에는 까닭·그때의 행 수·[다시 실행]이 서고 서버의 영어 문장은 없다', async () => {
  await openUnread(notFound);

  expect(body()).toContain(ko['chat_db.dbTableView.unreadTitle']);
  expect(body()).toContain('답할 때는 3행이었어요.');
  expect(body()).toContain(ko['chat_db.dbTableView.unreadRerunHint']);
  expect(body()).not.toContain('no such table');
  expect(tabLabel()).toBe('답의 표');
});

test('[다시 실행]은 그 자리 하나뿐이고, 돌린 결과가 오면 표와 위쪽 [실행]이 돌아온다', async () => {
  const tab = await openUnread(notFound);
  const run = vi.spyOn(DbSqlPane, 'run').mockResolvedValue();
  expect(document.getElementById('dbSqlRunBtn')).toBeNull();

  fireEvent.click(screen.getByTestId('db-view-rerun'));
  expect(run).toHaveBeenCalledTimes(1);

  const result: QueryResult = {
    columns: [{ name: 'a', dataType: '', numeric: false, groupDigits: false, comment: '' }], rows: [['x'], ['y']],
  };
  act(() => SqlTabs.captureOutcome(tab.sql, { result }));
  expect(screen.queryByTestId('db-view-unread')).toBeNull();
  expect(document.getElementById('dbSqlRunBtn')).not.toBeNull();
  expect(tabLabel()).toBe('답의 표 · 2행');
});

test('데이터 서버가 거절했으면 그 거절의 글이 까닭으로 선다', async () => {
  await openUnread(new TableError('table.refused', '이 표를 볼 권한이 없습니다.'));
  expect(body()).toContain('이 표를 볼 권한이 없습니다.');
});

test('소스가 앞 행만 준 표의 그때 행 수는 전체로 말하지 않는다', async () => {
  await openUnread(notFound, { more: true });
  expect(body()).toContain('답할 때는 3행 이상이었어요.');
});

test('문장을 돌릴 수 없는 사람에게는 [다시 실행] 대신 다시 물으라고 말한다', async () => {
  DbSqlPane.hidden = true;
  await openUnread(notFound);
  expect(screen.queryByTestId('db-view-rerun')).toBeNull();
  expect(body()).toContain(ko['chat_db.dbTableView.unreadAskHint']);
  expect(body()).not.toContain('SQL');
});

const foldButton = () => document.getElementById('dbSqlFoldBtn')!;
const folded = () => getComputedStyle(document.getElementById('dbSqlPane')!).display === 'none';

// 접힘은 CSS 가 한다 — class 만 보면 규칙이 빠져 편집기가 그대로 서 있어도 모른다.
function withStyles() {
  const style = document.createElement('style');
  // jsdom 은 시트 전체를 읽지 못한다 — 접는 규칙만 싣는다.
  style.textContent = /^\.db-view\.is-sql-folded[^}]*}/m.exec(readFileSync('src/session/workspace/workspace.css', 'utf8'))?.[0] ?? '';
  document.head.append(style);
  onTestFinished(() => style.remove());
}

test('SQL 을 펴 두는 사람에게도 다시 받지 못한 표의 SQL 은 접혀 서고, 편 것은 저장된 기본을 바꾸지 않는다', async () => {
  withStyles();
  await openUnread(notFound);
  expect(folded()).toBe(true);
  expect(foldButton().textContent).toBe(ko['chat_page.data.sqlFold.show']);

  fireEvent.click(foldButton());
  expect(folded()).toBe(false);
  expect(foldButton().textContent).toBe(ko['chat_page.data.sqlFold']);

  fireEvent.click(foldButton());
  expect(folded()).toBe(true);
  expect(ChatState.answerSqlFolded).toBe(false);
  expect(saveSettings).not.toHaveBeenCalled();
});

test('다시 실행한 결과가 오면 SQL 은 사람의 설정대로 돌아온다', async () => {
  withStyles();
  const tab = await openUnread(notFound);
  act(() => SqlTabs.captureOutcome(tab.sql, { result: { columns: [], rows: [] } }));
  expect(folded()).toBe(false);
});
