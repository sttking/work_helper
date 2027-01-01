// Purpose: invariant — 고친 SQL 탭은 페이지를 떠날 때 잃을 것이다. 탭은 서버에 남지 않아 새로고침·탭 닫기는 브라우저
// 확인창이, 로그아웃·언어 바꾸기는 앱 확인창이 고친 탭의 이름을 대고 묻는다. 편집기에 친 첫 글자부터이고, 다른 대화의 고친
// 탭도 세며, 저장한 탭과 손대지 않은 탭은 묻지 않는다.
// Rule: UX-I24
// web_quvi sql-tabs-unsaved-guard.test.mjs 를 옮긴 것 — 브라우저 확인창(beforeunload)은 작업 공간의 배선(initWorkspace)이 건다. quring에는
// 로그아웃·언어 바꾸기의 앱 확인창(UnsavedGuard)이 없어 그것을 보는 부분은 옮기지 않았다 — 고친 탭의 이름은 브라우저 확인창에 싣는
// 글로 본다.
import { beforeAll, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../settings/api', () => ({ getSettings: vi.fn(async () => ({ applied: {} })), saveSettings: vi.fn(async () => ({})) }));
vi.mock('./policy', () => ({ loadSurfacePolicy: vi.fn(async () => {}) }));

import { t } from '../../i18n';
import { MANUAL_SET, SqlTabs } from './db-sql-tabs';
import { DbSqlPane } from './db-sql-pane';
import { initWorkspace } from './session-hooks';
import { ChatState } from './state';

// 편집기는 활성 탭이 든 문장을 그대로 보인다 — 친 것은 테스트가 editorSql 로 넣는다.
let editorSql: string | null = null;

/** 브라우저가 떠나기 직전에 보내는 event — 막았는가(브라우저 확인창이 뜨는가)와 확인창에 실은 글을 돌려준다. */
function unload(): { prevented: boolean; message: unknown } {
  const event = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
  let message: unknown = '';
  Object.defineProperty(event, 'returnValue', { get: () => message, set: (v) => { message = v; } });
  window.dispatchEvent(event);
  return { prevented: event.defaultPrevented, message };
}

function answerTab(workflowId: string) {
  SqlTabs.openItems({ workflowId, items: [{ workflowId, index: 0, stored: false, question: workflowId, sql: 'SELECT 1', primary: true }],
    activate: false });
  return SqlTabs.tabs[SqlTabs.tabs.length - 1];
}

beforeAll(() => initWorkspace());

beforeEach(() => {
  SqlTabs.reset();
  editorSql = null;
  ChatState.currentSessionId = 'abc';
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => editorSql ?? SqlTabs.active()?.sql ?? '');
});

test('손대지 않은 탭과 빈 새 탭만 있으면 묻지 않는다', () => {
  answerTab('w1');
  SqlTabs.activeId = SqlTabs.open(SqlTabs.adhocSpec(''), { activate: false }).id;

  expect(unload().prevented).toBe(false);
});

test('편집기에 친 첫 글자부터 떠나기 전에 묻고, 그 판정이 탭을 바꾸지 않는다', () => {
  const tab = answerTab('w1');
  SqlTabs.activeId = tab.id;
  editorSql = 'SELECT 2';

  expect(unload().prevented, '아직 탭에 되받지 않은 문장도 잃을 것이다').toBe(true);
  expect(tab.sql).toBe('SELECT 1');
  expect(tab.dirty).toBe(false);

  editorSql = 'SELECT 1';
  expect(unload().prevented, '탭이 든 문장으로 되돌려 치면 잃을 것이 없다').toBe(false);
});

test('다른 대화의 고친 탭도 센다 — 페이지를 떠나면 모든 대화의 탭이 사라진다', () => {
  ChatState.currentSessionId = 'other';
  const tab = SqlTabs.open(SqlTabs.adhocSpec('SELECT 3'), { activate: false });
  expect(tab.set).toBe(MANUAL_SET);
  ChatState.currentSessionId = 'abc';

  expect(unload().prevented).toBe(true);
});

test('확인창은 고친 탭의 이름을 대고 묻는다 — 손대지 않은 탭은 이름에 오르지 않는다', () => {
  const tab = answerTab('w1');
  tab.sql = 'SELECT 2';
  tab.dirty = true;
  answerTab('w2');

  const { prevented, message } = unload();

  expect(prevented).toBe(true);
  expect(String(message)).toContain(t('chat_db.dbSqlTabs.leaveLabel').replace('{0}', SqlTabs.titleOf(tab)));
  expect(String(message), '손대지 않은 탭은 이름에 오르지 않는다').not.toContain('w2');
});

test('저장한 탭은 더 묻지 않는다', () => {
  const tab = answerTab('w1');
  SqlTabs.activeId = tab.id;
  editorSql = 'SELECT 2';
  expect(unload().prevented).toBe(true);

  SqlTabs.adoptSaved(7, 'saved one');

  expect(unload().prevented).toBe(false);
});
