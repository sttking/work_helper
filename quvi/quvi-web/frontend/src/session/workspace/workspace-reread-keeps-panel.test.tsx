// Purpose: invariant — 같은 대화를 다시 읽는 것은 대화를 떠난 것이 아니라 화면을 옮기지 않는다. 답이 끝나 대화를 다시 읽어도,
// 새 대화가 첫 답으로 자기 id 를 얻어도 열린 패널은 열린 채 같은 탭에 서 있다. 다른 대화로 옮겨 가면 패널이 닫힌다.
// Rule: CW-I3, CW-C18
// web_quvi workspace-reread-keeps-panel.test.mjs 를 옮긴 것 — quring의 대화 화면은 같은 대화의 줄을 다시 받을 때 작업 공간을 갈아 세우지
// 않고 그 줄만 ChatResult 로 넘긴다(useWorkspaceSession). quring은 질문 전에 대화를 만들어 id 없는 대화가 첫 답으로 id 를 얻는 길이
// 없어 그 경우는 옮기지 않았다.
import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../settings/api', () => ({ getSettings: vi.fn(async () => ({ applied: {} })), saveSettings: vi.fn(async () => ({})) }));
vi.mock('./policy', () => ({ loadSurfacePolicy: vi.fn(async () => {}) }));

import type { Row } from '../reducer';
import { navigate, usePath } from '../../shell/router';
import { ChatResult } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { DbSqlPane } from './db-sql-pane';
import { useWorkspaceSession } from './session-hooks';
import { applySurfacePolicy } from './state';
import { SURFACE_CANVAS, SURFACE_SQL, Workspace } from './workspace';

function Conversation({ id, entries, running }: { id: string; entries: Row[]; running: string | null }) {
  useWorkspaceSession(id, entries, running);
  return null;
}
function Screen({ entries = [], running = null }: { entries?: Row[]; running?: string | null }) {
  const id = decodeURIComponent(usePath().split('/')[2] ?? '');
  return id ? <Conversation id={id} entries={entries} running={running} /> : null;
}

const answerItem = (workflowId: string) => ({ workflowId, index: 0, stored: false, question: 'q', sql: 'SELECT 1', primary: true });

/** 사람이 답의 데이터 상자를 눌러 데이터 패널에 그 탭이 서 있다. */
function viewingAnswerTab() {
  SqlTabs.openItems({ workflowId: 'wf', items: [answerItem('wf')], activate: true, auto: false });
  return SqlTabs.active()!;
}

const later: Row[] = [
  { key: 'u2', workflowId: 'wf2', entry: { type: 'userMessage', id: 'u2', text: '이어서' } },
  { key: 'tc2', workflowId: 'wf2', entry: { type: 'toolCall', id: 'tc2', name: 'AskData', state: 'ok', tables: [{ columns: [{ name: 'a' }], rowCount: 1, sql: 'SELECT 2' }] } },
];
const finished: Row = { key: 'a2', workflowId: 'wf2', entry: { type: 'agentMessage', id: 'a2', text: '답', phase: 'final' } };

beforeEach(() => {
  SqlTabs.reset();
  ChatResult.reset();
  Workspace.reset();
  applySurfacePolicy(true);
  window.history.replaceState(null, '', '/session/abc');
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => SqlTabs.active()?.sql ?? '');
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

test('답이 끝나 같은 대화의 줄을 다시 받아도 데이터 패널은 열린 채 보던 탭에 서 있다', () => {
  const { rerender } = render(<Screen />);
  const tab = viewingAnswerTab();
  expect(Workspace.isOpen()).toBe(true);

  rerender(<Screen entries={later} running="wf2" />);
  rerender(<Screen entries={[...later, finished]} running={null} />);

  expect(Workspace.isOpen(), '다시 읽기가 패널을 닫지 않는다').toBe(true);
  expect(Workspace.activeSurface, '서 있던 SQL 탭이 Canvas 탭으로 옮겨 가지 않는다').toBe(SURFACE_SQL);
  expect(SqlTabs.activeId).toBe(tab.id);
  expect(SqlTabs.tabs.includes(tab)).toBe(true);
});

test('다른 대화로 옮겨 가면 패널이 닫히고 데이터 패널이 걷힌다', async () => {
  render(<Screen />);
  viewingAnswerTab();

  await act(async () => navigate('/session/xyz'));

  expect(window.location.pathname).toBe('/session/xyz');
  expect(Workspace.isOpen()).toBe(false);
  expect(Workspace.activeSurface).toBe(SURFACE_CANVAS);
  expect(SqlTabs.activeId).toBeNull();
});
