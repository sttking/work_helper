// Purpose: invariant — 대화에는 직접 연 데이터로 가는 제 문이 있다. 탭 줄의 [+] 는 그 묶음이 이미 서 있을 때만 보이므로, 입력칸 메뉴의 문이
// 닫힌 작업 공간을 그 묶음으로 세우고 목록을 연다.
// Rule: CW-I10, CW-C18
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

let surfaces: Record<string, boolean>;

vi.mock('../../auth/token', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../auth/token')>()),
  authFetch: (url: string, init?: RequestInit) => fetch(url, init),
}));

import { t } from '../../i18n';
import { SessionScreen } from '../SessionScreen';
import { MANUAL_SET, SqlTabs } from './db-sql-tabs';
import { SidebarSavedSql } from './sidebar-saved-sql';
import { ChatState } from './state';
import { Workspace } from './workspace';
import { WorkspaceList } from './workspace-list';

beforeEach(() => {
  surfaces = { sqlEditor: true, sqlSteps: true, resultExport: true };
  SqlTabs.reset();
  Workspace.reset();
  SidebarSavedSql.reset();
  WorkspaceList.open = false;
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) return new Response(new ReadableStream({ start() { /* 열린 채 */ } }), { status: 200 });
    if (url.startsWith('/api/chat-surfaces')) return new Response(JSON.stringify({ surfaces }), { status: 200 });
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

/** 입력칸 메뉴에서 그 문을 누른다 — 첨부가 닫힌 배포에서는 단추가 곧 그 문이다. */
async function pressDoor(label: string) {
  await waitFor(() => expect(document.getElementById('questionAddBtn')?.title).toContain(label));
  fireEvent.click(document.getElementById('questionOpenDataBtn') ?? document.getElementById('questionAddBtn')!);
}

test('아무것도 열지 않은 대화에서 입력칸의 문이 직접 연 데이터를 세우고 목록을 열어, 빈 편집기를 열 수 있다', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(ChatState.policy.sqlEditor).toBe(true));
  expect(Workspace.isOpen()).toBe(false);
  expect(document.getElementById('dbSqlTabAdd')!.hidden, '[+] 는 아직 손에 닿지 않는다').toBe(true);

  await pressDoor(t('chat_page.panel.openData'));

  expect(Workspace.isOpen()).toBe(true);
  expect(SqlTabs.currentSet).toBe(MANUAL_SET);
  expect(document.getElementById('dbSqlTabAdd')!.hidden).toBe(false);
  expect(screen.getByTestId('saved-sql-list')).toBeTruthy();
  fireEvent.click(document.getElementById('workspaceListBlank')!);
  expect(WorkspaceList.isOpen()).toBe(false);
  expect(SqlTabs.inSet(MANUAL_SET)).toHaveLength(1);
});

test('SQL 을 감춘 사람에게는 문이 저장된 데이터라 부르고, 고를 것이 하나도 없으면 서지 않는다', async () => {
  surfaces = {};
  render(<SessionScreen id="c1" />);
  await pressDoor(t('chat_page.panel.openSavedData'));
  expect(screen.getByTestId('saved-sql-list')).toBeTruthy();
  expect(document.getElementById('workspaceListBlank')).toBeNull();

  act(() => {
    SidebarSavedSql.available = false;
    WorkspaceList.close();
  });
  expect(document.getElementById('questionOpenDataBtn')).toBeNull();
  expect(document.getElementById('questionAddBtn')?.title ?? '').not.toContain(t('chat_page.panel.openSavedData'));
});
