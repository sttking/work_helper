// Purpose: invariant — 사람이 고친 SQL 탭은 묻지 않고 사라지지 않는다. 실행해도 고친 탭으로 남고, 탭 상한은 그 탭을 닫지 않고
// 넘긴 채 두며, 닫기는 묻고 거절하면 남기고, 같은 대화를 다시 읽어도 남는다. 다른 대화로 옮겨 가면 한 번 묻고, 머물면
// 주소와 탭이 그대로다. 대화를 지우면 묻지 않고, 그 대화의 고친 탭은 직접 연 데이터의 것까지 지금 대화의 직접 연 데이터로
// 옮겨 간다.
// Rule: CW-I19
// web_quvi sql-tabs-keep-edits.test.mjs 를 옮긴 것 — 대화를 옮기는 길은 셸의 navigate 와 대화 화면이 거는 고리(useWorkspaceSession)다.
// quring은 질문 전에 대화를 만들어 id 없는 대화가 첫 답으로 id 를 얻는 길이 없어 그 경우는 옮기지 않았고, 대화를 지우는 경우는 탭 줄이
// 받는 알림(`chat:conversation-deleted`)과 다음 대화로 갈아 세우기까지만 본다.
import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));
vi.mock('../../components/ConfirmDialog', () => ({ confirmDialog: vi.fn() }));
vi.mock('../../settings/api', () => ({ getSettings: vi.fn(async () => ({ applied: {} })), saveSettings: vi.fn(async () => ({})) }));
vi.mock('./policy', () => ({ loadSurfacePolicy: vi.fn(async () => {}) }));

import { confirmDialog } from '../../components/ConfirmDialog';
import { navigate, usePath } from '../../shell/router';
import { MANUAL_SET, SqlTabs, type Tab } from './db-sql-tabs';
import { DbSqlPane } from './db-sql-pane';
import { eventBus } from './event-bus';
import { initWorkspace, useWorkspaceSession } from './session-hooks';
import { ChatState } from './state';

let asked: string[];
let answer: boolean;
// 편집기는 활성 탭이 든 문장을 그대로 보인다 — 고친 것은 테스트가 editorSql 로 넣는다.
let editorSql: string | null = null;

/** 대화 화면 — 주소의 대화 하나에 작업 공간을 건다. */
function Conversation({ id }: { id: string }) {
  useWorkspaceSession(id, [], null);
  return null;
}
function Screen() {
  const id = decodeURIComponent(usePath().split('/')[2] ?? '');
  return id ? <Conversation id={id} /> : null;
}

const answerItem = (workflowId: string, index = 0) => ({ workflowId, index, stored: false, question: 'q', sql: 'SELECT 1', primary: true });

function answerTab(workflowId: string): Tab {
  SqlTabs.openItems({ workflowId, items: [answerItem(workflowId)], activate: false });
  return SqlTabs.tabs[SqlTabs.tabs.length - 1];
}

function edit(tab: Tab) {
  tab.sql = 'SELECT 2';
  tab.dirty = true;
}

const settle = () => act(async () => { for (let i = 0; i < 5; i++) await new Promise((r) => setTimeout(r, 0)); });

beforeAll(() => initWorkspace());

beforeEach(() => {
  SqlTabs.reset();
  asked = [];
  answer = false;
  editorSql = null;
  window.history.replaceState(null, '', '/session/abc');
  ChatState.currentSessionId = 'abc';
  vi.mocked(confirmDialog).mockImplementation(async (message) => { asked.push(String(message)); return answer; });
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => editorSql ?? SqlTabs.active()?.sql ?? '');
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

test('고쳐서 돌린 답 탭은 실행 뒤에도 고친 탭이고, 손으로 연 질의는 문장이 들면 고친 탭이다', () => {
  const tab = answerTab('wf');
  SqlTabs.activeId = tab.id;
  editorSql = 'SELECT 2';

  SqlTabs.captureOutcome('SELECT 2', { result: { columns: [], rows: [] } });

  expect(tab.dirty, '실행은 아직 안 돌린 표시를 지운다').toBe(false);
  expect(SqlTabs.touched(tab), '그래도 고친 문장은 그 탭에만 있다').toBe(true);

  const query = SqlTabs.open(SqlTabs.adhocSpec('SELECT 3'), { activate: false });
  expect(SqlTabs.touched(query)).toBe(true);
  const blank = SqlTabs.open(SqlTabs.adhocSpec(''), { activate: false });
  expect(SqlTabs.touched(blank), '빈 새 탭에는 잃을 것이 없다').toBe(false);
});

test('상한을 넘겨도 고친 탭은 닫지 않는다 — 남은 것이 고친 탭뿐이면 상한을 넘긴 채 두고, 새로 온 답도 선다', () => {
  const edited: Tab[] = [];
  for (let i = 0; i < 13; i++) {
    const tab = answerTab(`w${i}`);
    edit(tab);
    edited.push(tab);
  }
  const fresh = answerTab('fresh');

  expect(edited.every((t) => SqlTabs.tabs.includes(t)), '고친 탭 하나도 닫히지 않는다').toBe(true);
  expect(SqlTabs.tabs.includes(fresh), '새로 온 답이 서자마자 닫히면 아무 데도 남지 않는다').toBe(true);
  expect(SqlTabs.tabs.length).toBe(14);
});

test('고친 탭의 ✕ 는 묻고, 거절하면 탭이 남는다 — 손대지 않은 탭은 묻지 않고 닫힌다', async () => {
  const edited = answerTab('wf');
  edit(edited);
  const plain = answerTab('other');

  expect(await SqlTabs.close(edited.id)).toBe(false);
  expect(asked.length).toBe(1);
  expect(SqlTabs.tabs.includes(edited)).toBe(true);

  answer = true;
  expect(await SqlTabs.close(edited.id)).toBe(true);
  expect(SqlTabs.tabs.includes(edited)).toBe(false);

  asked = [];
  expect(await SqlTabs.close(plain.id)).toBe(true);
  expect(asked.length).toBe(0);
});

test('같은 대화를 다시 읽으면 고친 탭도 손대지 않은 탭도 그대로 남는다', () => {
  const edited = answerTab('wf');
  edit(edited);
  const plain = answerTab('other');

  SqlTabs.clear({ reread: true });

  expect(SqlTabs.tabs.includes(edited)).toBe(true);
  expect(SqlTabs.tabs.includes(plain)).toBe(true);
});

test('다른 대화로 옮겨 가면 고친 탭 수를 적어 한 번 묻고, 머물면 대화·주소·탭이 그대로다', async () => {
  render(<Screen />);
  const a = answerTab('wf-a');
  const b = answerTab('wf-b');
  edit(a);
  edit(b);
  answerTab('wf-c');

  await act(async () => navigate('/session/xyz'));
  await settle();

  expect(asked).toEqual(['chat_db.dbSqlTabs.leaveEditedConfirm 2']);
  expect(ChatState.currentSessionId).toBe('abc');
  expect(window.location.pathname).toBe('/session/abc');
  expect(SqlTabs.tabs.length).toBe(3);

  answer = true;
  asked = [];
  await act(async () => navigate('/session/xyz'));
  await settle();
  expect(asked.length).toBe(1);
  expect(window.location.pathname).toBe('/session/xyz');
  expect(ChatState.currentSessionId).toBe('xyz');
  expect(SqlTabs.tabs.length, '옮겨 가기에 동의하면 그 대화의 탭은 고친 것까지 닫힌다').toBe(0);
});

test('고친 탭이 없으면 묻지 않고 옮겨 가고, 같은 대화로 가는 길은 묻지 않는다', async () => {
  render(<Screen />);
  edit(answerTab('wf-edited'));

  await act(async () => navigate('/session/abc?from=recent'));
  await settle();
  expect(asked.length, '같은 대화로 가는 길').toBe(0);

  SqlTabs.tabs = [];
  answerTab('wf');
  await act(async () => navigate('/'));
  await settle();
  expect(asked.length).toBe(0);
  expect(window.location.pathname).toBe('/');
});

test('화면의 대화를 지우면 그 대화의 고친 탭은 직접 연 데이터의 것까지 다음 대화의 직접 연 데이터로 옮긴다', () => {
  ChatState.currentSessionId = 'deleted-here';
  const editedAnswer = answerTab('wf');
  edit(editedAnswer);
  const editedManual = SqlTabs.open(SqlTabs.adhocSpec('SELECT 3'), { activate: false });
  const blank = SqlTabs.open(SqlTabs.adhocSpec(''), { activate: false });

  eventBus.emit('chat:conversation-deleted', { sessionId: 'deleted-here' });
  // 지운 뒤 새 대화로 옮겨 간다 — 대화 화면이 다음 대화의 것으로 갈아 세운다.
  ChatState.currentSessionId = null;
  SqlTabs.clear();

  expect(SqlTabs.tabs.includes(blank), '손대지 않은 탭은 돌아올 대화가 없어 버린다').toBe(false);
  expect(SqlTabs.inSet(MANUAL_SET)).toEqual([editedAnswer, editedManual]);
});

test('보고 있지 않은 대화를 지워도 그 대화에서 고친 탭은 지금 대화의 직접 연 데이터로 옮긴다', () => {
  ChatState.currentSessionId = 'deleted-away';
  const editedManual = SqlTabs.open(SqlTabs.adhocSpec('SELECT 3'), { activate: false });
  const blank = SqlTabs.open(SqlTabs.adhocSpec(''), { activate: false });
  ChatState.currentSessionId = 'xyz';

  eventBus.emit('chat:conversation-deleted', { sessionId: 'deleted-away' });

  expect(ChatState.currentSessionId, '보던 대화는 그대로다').toBe('xyz');
  expect(SqlTabs.tabs.includes(blank)).toBe(false);
  expect(SqlTabs.inSet(MANUAL_SET)).toEqual([editedManual]);
});
