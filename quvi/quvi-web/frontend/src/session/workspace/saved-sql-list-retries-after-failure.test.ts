// Purpose: incident — 2026-11-01 (#2644) 채팅 화면 Saved SQL 목록을 한 번 못 받으면 받았다는 표시가 먼저 서 있어, 다시 탭을 열어도
// 다시 받지 않고 실패 안내에 멈춰 있었다. 못 받은 목록은 다음에 탭을 열 때 다시 받고, 받는 중이거나 받은 목록은 다시 묻지 않는다.
// web_quvi saved-sql-list-retries-after-failure.test.mjs 를 옮긴 것 — 목록은 quvi-data 의 화면 도구 ListSavedSql 이다.
import { expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
}));

import { DataError, screenCall } from './data-api';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';

test('못 받은 목록은 다음에 탭을 열 때 다시 받고, 받는 중이거나 받은 목록은 다시 묻지 않는다', async () => {
  ChatState.currentSessionId = 's';
  SidebarSavedSql.reset();
  let listRequests = 0;
  let failing = true;
  let gate: Promise<void> | null = null;
  vi.mocked(screenCall).mockImplementation(async () => {
    listRequests++;
    if (gate) await gate;
    if (failing) throw new DataError('data.unavailable', 'the data server could not be reached');
    return { result: { items: [{ id: 1, title: 'alpha', sql: 'select 1', mine: true, shared: false, sharedBy: null }],
      folders: { folders: [], assign: {} }, mayShare: false } };
  });

  SidebarSavedSql.ensureLoaded();
  await SidebarSavedSql.loading;
  expect(listRequests).toBe(1);
  expect(SidebarSavedSql.loaded, 'a failed fetch does not count as loaded').toBe(false);
  expect(SidebarSavedSql.state.kind).toBe('failed');

  failing = false;
  let open!: () => void;
  gate = new Promise((resolve) => { open = resolve; });
  SidebarSavedSql.ensureLoaded();
  const pending = SidebarSavedSql.loading;
  expect(pending, 'the next open fetches again').toBeTruthy();
  SidebarSavedSql.ensureLoaded();
  expect(listRequests, 'a second open while fetching does not ask again').toBe(2);
  open();
  gate = null;
  await pending;
  expect(SidebarSavedSql.loaded).toBe(true);
  expect(SidebarSavedSql.items.map((i) => i.id)).toEqual([1]);

  SidebarSavedSql.ensureLoaded();
  expect(SidebarSavedSql.loading, 'a received list is not fetched again').toBeNull();
  expect(listRequests).toBe(2);
});

test('quvi 에 Saved SQL 도구가 없는 배포에서는 목록과 저장이 서지 않는다', async () => {
  ChatState.currentSessionId = 's';
  SidebarSavedSql.reset();
  vi.mocked(screenCall).mockRejectedValue(new DataError('data.notFound', 'this data server has no such tool'));

  await SidebarSavedSql.load();

  expect(SidebarSavedSql.available).toBe(false);
});
