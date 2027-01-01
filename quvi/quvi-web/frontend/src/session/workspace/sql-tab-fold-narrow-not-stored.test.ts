// Purpose: invariant — 좁은 화면에서 답 SQL 의 접기를 눌러도 저장된 선택(답 탭의 기본)은 바뀌지 않고 그 탭만 바뀐다. 넓은 화면에서 누르면 저장된다.
// Rule: CW-I16
// web_quvi sql-tab-fold-narrow-not-stored.test.mjs 를 옮긴 것 — 접기 단추(#dbSqlFoldBtn)는 SqlTabs.toggleFold 를 부르고, 저장은
// 사람의 설정(`answerSqlFolded`)이다.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../settings/api', () => ({ saveSettings: vi.fn(async () => ({})) }));

import { saveSettings } from '../../settings/api';
import { SqlTabs } from './db-sql-tabs';
import { ChatState } from './state';

const narrow = { matches: false, addEventListener: () => {} };
window.matchMedia = (() => narrow) as unknown as typeof window.matchMedia;

function openAnswerTab() {
  SqlTabs.reset();
  SqlTabs.openItems({
    workflowId: 'wf', items: [{ workflowId: 'wf', index: 0, stored: false, question: 'q', sql: 'SELECT 1', primary: true }], activate: true,
  });
  const tab = SqlTabs.tabs.find((t) => t.kind === 'answer')!;
  SqlTabs.activeId = tab.id;
  return tab;
}

beforeEach(() => {
  vi.mocked(saveSettings).mockClear();
});

test('좁은 화면에서 답 SQL 접기를 눌러도 저장된 기본은 그대로다', () => {
  SqlTabs.init();
  ChatState.answerSqlFolded = true;
  const tab = openAnswerTab();

  narrow.matches = true;
  SqlTabs.toggleFold();

  expect(tab.sqlFolded, '그 탭은 열린다').toBe(false);
  expect(ChatState.answerSqlFolded, '다음 답 탭의 기본은 그대로').toBe(true);
  expect(saveSettings, '서버에 저장하지 않는다').not.toHaveBeenCalled();
});

test('넓은 화면에서 답 SQL 접기를 누르면 다음 답 탭의 기본으로 저장된다', () => {
  ChatState.answerSqlFolded = true;
  const tab = openAnswerTab();

  narrow.matches = false;
  SqlTabs.toggleFold();

  expect(tab.sqlFolded).toBe(false);
  expect(ChatState.answerSqlFolded).toBe(false);
  expect(vi.mocked(saveSettings).mock.calls).toEqual([[{ answerSqlFolded: false }]]);
});
