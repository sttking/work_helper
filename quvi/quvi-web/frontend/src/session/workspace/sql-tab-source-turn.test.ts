// Purpose: invariant — 답의 항목 탭은 그 표를 만든 답의 turn 을 출처로 든다. Orchestrator 답은 위임한 답의 표를 그 답의 좌표로
// 싣기 때문에 한 답의 탭들이 서로 다른 turn 을 가리킬 수 있고, 저장이 보내는 (turn, 항목 번호)는 실재하는 항목이어야 한다.
// 위임한 답 둘이 같은 번호를 들어도 탭이 서로를 덮지 않는다.
// web_quvi sql-tab-source-turn.test.mjs 를 옮긴 것. quring의 ChatResult 는 항목의 turn 을 늘 그 답의 turn 으로 싣지만, 탭 줄은
// 항목이 출처 turn 을 따로 실어 오는 길을 그대로 든다 — 그 판정을 SqlTabs 에서 직접 본다.
import { beforeEach, expect, test } from 'vitest';
import { SqlTabs } from './db-sql-tabs';

const item = (workflowId: string, index: number) => ({ workflowId, index, stored: false, question: 'q', sql: 'SELECT 1', primary: false });

beforeEach(() => SqlTabs.reset());

test('위임한 답의 표를 실은 탭은 그 표를 만든 turn 을 출처로 보낸다', () => {
  SqlTabs.openItems({ workflowId: 'orch', items: [item('delegated-a', 0), item('delegated-b', 0)], activate: false });

  const answers = SqlTabs.tabs.filter((t) => t.kind === 'answer');
  expect(answers.length, '같은 번호의 위임 항목 둘이 한 탭으로 겹치지 않는다').toBe(2);
  expect(answers.map((t) => SqlTabs.sourceTurnOf(t)!.workflowId)).toEqual(['delegated-a', 'delegated-b']);
  expect(answers.every((t) => t.workflowId === 'orch'), '탭 묶음은 도착한 답의 turn 이다').toBe(true);
});

test('자기 답의 표는 자기 turn 을 출처로 보낸다', () => {
  SqlTabs.openItems({ workflowId: 'own', items: [item('own', 2)], activate: false });

  expect(SqlTabs.sourceTurnOf(SqlTabs.tabs[0])).toEqual({ workflowId: 'own', index: 2, sqlEdited: false });
});
