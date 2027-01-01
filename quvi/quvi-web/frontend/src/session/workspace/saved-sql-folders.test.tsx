// Purpose: invariant — 채팅 화면 Saved SQL 목록의 폴더 묶음. 폴더를 하나도 안 만든 사람의 목록은 머리 없이 예전 그대로 평평하다.
// 검색어가 걸리면 걸린 것이 없는 폴더는 세우지 않지만 "폴더 없음" 은 늘 선다(폴더에서 빼려면 놓을 자리가 있어야 한다).
// 없는 폴더를 가리키는 배치(다른 곳에서 막 지운 폴더)의 항목은 "폴더 없음" 아래에 선다 — 목록에서 사라지지 않는다.
// Rule: LF-C3, LF-A1
// web_quvi saved-sql-folders.test.mjs 를 옮긴 것 — 목록은 작업 공간을 채우는 창(WorkspacePanel 의 목록 창)의 「Saved SQL」 탭이 그린다.
import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test } from 'vitest';

import { SavedSqlFolders } from './saved-sql-folders';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';
import { WorkspaceList } from './workspace-list';
import { WorkspacePanel } from './WorkspacePanel';

afterEach(cleanup);

beforeEach(() => {
  localStorage.clear();
  SavedSqlFolders.reset();
  SidebarSavedSql.reset();
  ChatState.currentSessionId = 's';
});

const item = (id: number, title: string) => ({ id, title, sql: `select ${id}`, mine: true, shared: false, sharedBy: null });

/** 목록을 위에서부터 읽은 줄: 폴더 머리는 `folder:<id>`(폴더 없음은 `folder:`), 행은 Saved SQL id. */
function rendered({ folders, assign, filter = '' }: { folders: { id: string; name: string }[]; assign: Record<string, string>; filter?: string }) {
  SavedSqlFolders.adopt({ folders, assign });
  Object.assign(SidebarSavedSql, { items: [item(1, 'alpha'), item(2, 'beta'), item(3, 'gamma')], filter, activeId: null,
    loaded: true, state: { kind: 'ready' } });
  render(<WorkspacePanel />);
  act(() => {
    WorkspaceList.show();
  });
  const list = document.getElementById('sidebarSavedSqlList')!;
  return [...list.children].map((el) => (el.classList.contains('sidebar-saved-folder')
    ? `folder:${(el as HTMLElement).dataset.savedFolder}`
    : Number((el as HTMLElement).dataset.savedSqlId)));
}

test('폴더가 없으면 머리 없이 행만, 받은 순서 그대로 선다', () => {
  expect(rendered({ folders: [], assign: {} })).toEqual([1, 2, 3]);
  expect(document.querySelector('.sidebar-report-item-folder')).toBeNull();
});

test('폴더가 있으면 만든 순서대로 서고 폴더 없음이 끝에 선다', () => {
  expect(rendered({ folders: [{ id: 'f1', name: 'F1' }, { id: 'f2', name: 'F2' }], assign: { 3: 'f1' } }))
    .toEqual(['folder:f1', 3, 'folder:f2', 'folder:', 1, 2]);
});

test('검색어가 걸리면 걸린 것이 없는 폴더는 감추고 폴더 없음은 남긴다', () => {
  expect(rendered({ folders: [{ id: 'f1', name: 'F1' }, { id: 'f2', name: 'F2' }], assign: { 1: 'f1', 3: 'f2' }, filter: 'alpha' }))
    .toEqual(['folder:f1', 1, 'folder:']);
});

test('없는 폴더를 가리키는 배치의 항목은 폴더 없음 아래에 선다', () => {
  expect(rendered({ folders: [{ id: 'f1', name: 'F1' }], assign: { 2: 'gone' } })).toEqual(['folder:f1', 'folder:', 1, 2, 3]);
});
