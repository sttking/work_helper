// Purpose: incident — 2026-12-10 (#9860 UX-1210-36), 접힌 「중간 조회 n개 ▾」 칸의 ✕ 가 ▾ 바로 옆에 떠서 펼치려던 손이 중간 조회를 말없이
// 닫았고, 남은 답의 표 탭은 「답의 표」 이름을 잃고 질문 글로 바뀌어 같은 표인지 다시 확인해야 했다. 접힌 칸에는 ✕ 가 없고 닫기는 그
// 칸의 메뉴 끝에 서며, 중간 조회를 닫아도 답의 표는 「답의 표」 로 남고, 답의 상자를 다시 누르면 닫은 중간 조회가 돌아온다.
// web_quvi sql-tab-mids-close-in-menu.test.mjs 를 옮긴 것 — 접힌 칸과 메뉴는 데이터 패널(WorkspacePanel)이 그린다.
import { act, cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));
vi.mock('../../components/ConfirmDialog', () => ({ confirmDialog: vi.fn(async () => true) }));

import type { Row } from '../reducer';
import type { TableHead } from '../types';
import { ChatResult } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { applySurfacePolicy } from './state';
import { WorkspacePanel } from './WorkspacePanel';

const QUESTION = '연도별 거래 건수를 최근 3개 연도만 보여줘';

function openAnswer() {
  SqlTabs.openItems({
    workflowId: 'wf',
    items: [
      { index: 0, stored: false, sql: 'SELECT 1', question: QUESTION },
      { index: 1, stored: false, sql: 'SELECT 2', question: QUESTION, primary: true, rows: 5 },
    ],
    activate: false,
  });
  const [mid, primary] = SqlTabs.tabs;
  return { mid, primary };
}

beforeEach(() => {
  SqlTabs.reset();
  ChatResult.reset();
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

test('접힌 중간 조회 칸에는 ✕ 가 없고, 닫기는 칸의 메뉴 끝에 선다', () => {
  openAnswer();
  SqlTabs.currentSet = 'turn:wf';
  render(<WorkspacePanel />);

  const chip = document.querySelector<HTMLElement>('.db-sql-tab--group')!;
  expect(chip).not.toBeNull();
  expect(chip.querySelector('.db-sql-tab-close')).toBeNull();

  act(() => { fireEvent.click(chip); });
  const items = [...document.querySelectorAll('.ctx-menu-item')].map((el) => el.textContent);
  expect(items).toEqual(['chat_db.dbSqlTabs.midQuery 1', 'chat_db.dbSqlTabs.closeMidQueries']);
});

test('중간 조회를 다 닫아도 남은 답의 표는 질문이 아니라 답의 표로 선다', async () => {
  const { mid, primary } = openAnswer();

  await SqlTabs.closeAll([mid.id]);

  expect(SqlTabs.tabs).toEqual([primary]);
  expect(SqlTabs.labelOf(primary, { row: true })).toBe(`chat_db.dbSqlTabs.answerTableRows ${(5).toLocaleString()}`);
  expect(SqlTabs.labelOf(primary, { full: true })).toBe('chat_db.dbSqlTabs.answerTable');
});

test('중간 조회를 닫은 뒤 답의 상자를 누르면 닫은 중간 조회가 다시 선다', async () => {
  const item = (n: number, rows: number): TableHead => ({ columns: [{ name: 'a' }], rowCount: rows, sql: `SELECT ${n}` });
  const rows: Row[] = [
    { key: 'u1', workflowId: 'wf', entry: { type: 'userMessage', id: 'u1', text: QUESTION } },
    { key: 'tc1', workflowId: 'wf', entry: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok', tables: [item(0, 3), item(1, 5)] } },
    { key: 'a1', workflowId: 'wf', entry: { type: 'agentMessage', id: 'a1', text: '답', phase: 'final' } },
  ];
  applySurfacePolicy(true);
  // 답이 이 화면에서 돌다가 끝났다 — 그 답의 탭이 선다.
  ChatResult.sync('s', rows.slice(0, 2), 'wf');
  ChatResult.sync('s', rows, null);
  const mid = SqlTabs.tabs.find((t) => !t.primary)!;
  // 패널을 올리는 일은 화면이 있어야 한다 — 어느 탭이 서는지만 본다.
  vi.spyOn(SqlTabs, 'activate').mockReturnValue(true);

  await SqlTabs.closeAll([mid.id]);
  expect(SqlTabs.tabs.length).toBe(1);

  ChatResult.openTab('wf', 1);

  expect(SqlTabs.tabs.map((t) => t.index).sort()).toEqual([0, 1]);
});
