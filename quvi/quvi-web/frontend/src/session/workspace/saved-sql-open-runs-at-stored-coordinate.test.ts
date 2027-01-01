// Purpose: invariant — DB 화면에서 연 Saved SQL 은 저장된 좌표에서만 돈다. 좌표가 이 Universe 의 소스가 아니거나 비었는데 소스가
// 하나가 아니면 돌리지 않고 그 까닭을 말하며, 탭은 서 있다. 어느 경우에도 보는 사람의 편집기 길(ExecuteSql)로 내려가지 않는다.
// Rule: CR-I21
// web_quvi saved-sql-open-runs-at-stored-coordinate.test.mjs 를 옮긴 것 — quring 화면에는 소스 목록이 없어 좌표의 판정(같은 표)은
// quvi-data 의 RunSavedSql 이 한다. 화면은 저장물의 id 만 보내고(소스를 고르는 인자가 없다) 그 답대로 그리거나 까닭을 말한다. 저장물을
// 고친 문장은 그 사람의 새 문장이라 편집기 길로 간다.
import { waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));
vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  runSql: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { showAlert } from '../../components/Toast';
import { runSql, screenCall } from './data-api';
import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';
import { Workspace } from './workspace';

let typed: string | null = null;

beforeEach(() => {
  vi.clearAllMocks();
  SqlTabs.reset();
  Workspace.reset();
  Workspace.opened = true;
  ChatState.currentSessionId = 'abc';
  DbSqlPane.running = false;
  DbSqlPane.runnable = true;
  DbSqlPane.hidden = false;
  typed = null;
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => typed ?? SqlTabs.active()?.sql ?? '');
  SqlTabs.init();
});

const item = { id: 31, title: 't', sql: 'SELECT 1', mine: true, shared: false, sharedBy: null };

test('연 저장물은 그 id 로만 돌고 — 소스를 싣지 않는다 — 결과가 그 탭에 선다', async () => {
  vi.mocked(screenCall).mockResolvedValue({ result: { ran: true, columns: [{ name: 'n', dataType: 'INTEGER', numeric: true }],
    rows: [[1]], truncated: false, accessNotices: [], resolvedNames: [] } });

  SidebarSavedSql.open(item);
  await waitFor(() => expect(SqlTabs.active()?.result).toBeTruthy());

  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('abc', 'saved-sql.run', { id: 31 }, undefined);
  expect(vi.mocked(runSql), '보는 사람의 편집기 길로 내려가지 않는다').not.toHaveBeenCalled();
  expect(SqlTabs.active()!.owner).toEqual({ kind: 'saved', id: 31 });
  expect(SqlTabs.active()!.result!.rows).toEqual([[1]]);
});

test('좌표가 이 Universe 에서 빠졌으면 탭은 서도 돌리지 않고 없는 소스를 말한다', async () => {
  vi.mocked(screenCall).mockResolvedValue({ result: { ran: false, notRun: 'sourceGone', savedOn: 7 } });

  SidebarSavedSql.open(item);
  await waitFor(() => expect(vi.mocked(showAlert)).toHaveBeenCalled());

  expect(SqlTabs.active()?.owner, '문장은 탭에 선다').toEqual({ kind: 'saved', id: 31 });
  expect(vi.mocked(showAlert).mock.calls[0][0]).toContain('chat_db.sidebarSavedSql.sourceGone');
  expect(vi.mocked(showAlert).mock.calls[0][0]).toContain('source 7');
  expect(vi.mocked(runSql)).not.toHaveBeenCalled();
});

test('좌표가 비었고 이 Universe 의 DB Source 가 여럿이면 돌리지 않는다', async () => {
  vi.mocked(screenCall).mockResolvedValue({ result: { ran: false, notRun: 'sourceUnknown' } });

  SidebarSavedSql.open(item);
  await waitFor(() => expect(vi.mocked(showAlert)).toHaveBeenCalled());

  expect(vi.mocked(showAlert).mock.calls[0][0]).toBe('chat_db.sidebarSavedSql.sourceUnknown');
  expect(vi.mocked(runSql)).not.toHaveBeenCalled();
});

test('저장물을 고친 문장은 그 사람의 새 문장이라 편집기 길로 간다', async () => {
  vi.mocked(screenCall).mockResolvedValue({ result: { ran: true, columns: [], rows: [] } });
  vi.mocked(runSql).mockResolvedValue({ columns: [{ name: 'n' }], rows: [[2]] });
  SidebarSavedSql.open(item);
  await waitFor(() => expect(vi.mocked(screenCall)).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(DbSqlPane.running).toBe(false));

  typed = 'SELECT 2';
  await DbSqlPane.run();

  expect(vi.mocked(runSql)).toHaveBeenCalledWith('abc', { sql: 'SELECT 2' }, undefined);
  expect(vi.mocked(screenCall)).toHaveBeenCalledTimes(1);
});
