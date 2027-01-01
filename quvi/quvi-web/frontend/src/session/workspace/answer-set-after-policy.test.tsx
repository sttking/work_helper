// Purpose: invariant — 다시 연 대화의 답은 사람의 자리(sqlSteps)가 기록보다 늦게 와도 데이터 상자가 세는 수와 선 탭의 수가 같다.
// 하나로만 선 채 남으면 상자를 눌러도 중간·실패 항목에 닿지 못한다.
// Rule: CW-C17
import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

let arrive: (surfaces: Record<string, boolean>) => Promise<void>;
vi.mock('../../settings/api', () => ({ getSettings: vi.fn(async () => ({ applied: {} })), saveSettings: vi.fn(async () => ({})) }));
vi.mock('../../auth/token', () => ({
  authFetch: vi.fn((url: string) => (url.startsWith('/api/chat-surfaces')
    ? new Promise<Response>((resolve) => {
      arrive = async (surfaces) => { resolve(new Response(JSON.stringify({ surfaces }), { status: 200 })); };
    })
    : Promise.resolve(new Response('{}', { status: 404 })))),
}));

import type { Row } from '../reducer';
import type { Entry } from '../types';
import { ChatResult } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { dataBoxFor } from './result-box';
import { useWorkspaceSession } from './session-hooks';
import { ChatState } from './state';
import { Workspace } from './workspace';

const row = (entry: unknown): Row => ({ key: (entry as Entry).id as string, workflowId: 'wf', entry: entry as Entry });
const reopened: Row[] = [
  row({ type: 'userMessage', id: 'u', text: 'q' }),
  row({ type: 'toolCall', id: 'tc', name: 'AskData', state: 'ok', tables: [
    { columns: [], sql: 'SELECT 0', error: 'boom' },
    { columns: [{ name: 'a' }], rowCount: 1, sql: 'SELECT 1' },
    { columns: [{ name: 'a' }], rowCount: 2, sql: 'SELECT 2' },
  ] }),
  row({ type: 'agentMessage', id: 'a', text: '답', phase: 'final' }),
];

function Conversation() {
  useWorkspaceSession('c1', reopened, null);
  return null;
}
const indexes = () => SqlTabs.tabs.filter((t) => t.kind === 'answer').map((t) => t.index).sort();

beforeEach(() => {
  SqlTabs.reset();
  ChatResult.reset();
  Workspace.reset();
});
afterEach(cleanup);

test('기록이 먼저 와 하나로 선 답은 자리가 열리면 모든 항목으로 서고, 패널은 닫힌 채다', async () => {
  render(<Conversation />);
  expect(indexes(), '자리를 모르는 동안은 마지막 성공 항목 하나').toEqual([2]);

  await act(async () => { await arrive({ sqlEditor: true, sqlSteps: true, resultExport: true }); });

  await vi.waitFor(() => expect(indexes()).toEqual([0, 1, 2]));
  const box = dataBoxFor(ChatResult.turns.get('wf')!)!;
  expect(box.count + box.failedCount).toBe(3);
  expect(Workspace.isOpen()).toBe(false);
});

test('자리가 없는 사람에게는 자리가 온 뒤에도 마지막 성공 항목 하나만 선다', async () => {
  render(<Conversation />);

  await act(async () => { await arrive({ sqlEditor: true, sqlSteps: false, resultExport: true }); });

  await vi.waitFor(() => expect(ChatState.policy.sqlEditor).toBe(true));
  expect(indexes()).toEqual([2]);
  expect(dataBoxFor(ChatResult.turns.get('wf')!)!.count).toBe(1);
});
