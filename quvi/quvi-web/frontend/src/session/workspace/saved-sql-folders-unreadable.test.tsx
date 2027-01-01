// Purpose: invariant — 채팅 화면 Saved SQL 목록의 폴더를 읽지 못하면 목록은 폴더 없이 서고, 거절될 [새 폴더] 는 내밀지 않는다.
// web_quvi saved-sql-folders-unreadable.test.mjs 를 옮긴 것 — 폴더는 목록(ListSavedSql)과 한 답에 오고, 못 읽었으면 `folders` 가 null 이다.
import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { showAlert } from '../../components/Toast';
import { screenCall } from './data-api';
import { SavedSqlFolders } from './saved-sql-folders';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';
import { WorkspaceList } from './workspace-list';
import { WorkspacePanel } from './WorkspacePanel';

afterEach(cleanup);

beforeEach(() => {
  SavedSqlFolders.reset();
  SidebarSavedSql.reset();
  ChatState.currentSessionId = 's';
});

let readable = false;
vi.mocked(screenCall).mockImplementation(async () => ({
  result: { items: [], folders: readable ? { folders: [{ id: 'f1', name: 'F1' }], assign: {} } : null, mayShare: false },
}));

const newFolder = () => document.getElementById('sidebarSavedSqlNewFolder') as HTMLButtonElement;

test('폴더를 읽지 못하면 폴더 없이 두고 [새 폴더] 를 감추며, 알림은 한 번이다', async () => {
  render(<WorkspacePanel />);
  act(() => {
    WorkspaceList.show();
  });
  await act(() => SidebarSavedSql.loading!);
  expect(SavedSqlFolders.groupsOf([], false).length, 'only "No folder" stands').toBe(1);
  expect(newFolder().hidden).toBe(true);

  await act(() => SidebarSavedSql.load());
  expect(vi.mocked(showAlert)).toHaveBeenCalledTimes(1);
});

test('다시 읽히면 [새 폴더] 가 돌아온다', async () => {
  readable = true;
  render(<WorkspacePanel />);
  act(() => {
    WorkspaceList.show();
  });
  await act(() => SidebarSavedSql.loading!);
  expect(SavedSqlFolders.groupsOf([], false).map((g) => g.id)).toEqual(['f1', '']);
  expect(newFolder().hidden).toBe(false);
});
