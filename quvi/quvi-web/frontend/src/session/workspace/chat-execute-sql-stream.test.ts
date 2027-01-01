// Purpose: invariant — 채팅 진행 칸의 과정 SQL 은 사람이 DB 도구에서 돌려 볼 문장 하나뿐이다. 스트리밍이 켜져 SQL agent 가 쓰는
// ExecuteSql 의 sql 인자가 조각(tool_use_partial)으로 와도 그 글(Semantic Layer 어휘)은 SQL 로 그려지지 않고, 회차에는 SQL 을 쓰는
// 중이라는 줄만 선다. SQL 칸은 회차 요약(node_summary)이 가져온 문장으로만 선다 — "쓴 SQL 이 떴다가 다른 SQL 로 바뀌는" 단계가 없다.
// GetTableSchema 가 고르는 테이블 목록도 JSON 조각으로 흘리지 않고, 회차 요약이 이름표를 단 한 줄(대괄호·따옴표 없이)로 세운다.
// 회차가 여럿이면 회차마다 제 문장이 한 번씩 서고, 화면에 없는 대화의 회차도 같다(그 대화의 기록에도 쓰는 중인 문장이 쌓이지 않는다).
// Rule: WI-C9
// web_quvi chat-execute-sql-stream.test.mjs 가운데 작업 공간의 것(과정 SQL 의 탭)을 옮긴 것. quring은 도구 인자를 조각으로 흘리지 않는다
// — 도는 턴의 ExecuteSql 도구 호출이 문장(`sql`)을 들고 오면 그 문장 하나가 과정 탭으로 선다. 진행 칸의 글(쓰는 중이라는 줄)·
// GetTableSchema 의 이름표·화면에 없는 대화의 기록은 대화 화면의 몫이라 옮기지 않았다.
import { beforeEach, expect, test } from 'vitest';
import type { Row } from '../reducer';
import type { Entry } from '../types';
import { ChatResult } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { applySurfacePolicy } from './state';

const UNSHAPED = 'SELECT t.YM, SUM(t.WIP_QTY) FROM DW.PRD_WIP_MON t GROUP BY t.YM';
const UNSHAPED_2 = 'SELECT t.YM FROM DW.PRD_WIP_MON t WHERE t.YM = 202610';

const question: Row = { key: 'u1', workflowId: 'wf-a', entry: { type: 'userMessage', id: 'u1', text: '월별 재공 수량' } };
/** 도는 ExecuteSql 호출 — 문장이 아직 없으면(쓰는 중) `sql` 이 없다. */
const executeSql = (id: string, sql?: string, state: 'run' | 'ok' = sql ? 'ok' : 'run'): Row =>
  ({ key: id, workflowId: 'wf-a', entry: { type: 'toolCall', id, name: 'sql.execute', state, ...(sql ? { sql } : {}) } as Entry });
const answer: Row = { key: 'a1', workflowId: 'wf-a', entry: { type: 'agentMessage', id: 'a1', text: '답', phase: 'final' } };

const steps = () => SqlTabs.tabs.filter((t) => t.kind === 'step');

beforeEach(() => {
  SqlTabs.reset();
  ChatResult.reset();
  applySurfacePolicy(true); // 과정 SQL 은 한 답의 SQL 을 다 보는 자리가 열린 사람에게만 선다
});

test('쓰는 중인 ExecuteSql 은 탭이 되지 않고, 호출이 든 문장이 과정 탭으로 선다', () => {
  ChatResult.sync('s', [question, executeSql('x1')], 'wf-a');
  expect(steps(), '문장이 없는 호출은 탭을 세우지 않는다').toEqual([]);

  ChatResult.sync('s', [question, executeSql('x1', UNSHAPED)], 'wf-a');

  expect(steps().map((t) => t.sql)).toEqual([UNSHAPED]);
  expect(steps()[0].kept).toBe(true);
});

test('여러 회차 — 회차마다 제 과정 SQL 이 한 번씩 서고, 답이 와도 남는다', () => {
  ChatResult.sync('s', [question, executeSql('x1', UNSHAPED)], 'wf-a');
  ChatResult.sync('s', [question, executeSql('x1', UNSHAPED), executeSql('x2')], 'wf-a');
  expect(steps().map((t) => t.sql), '둘째 회차는 문장이 오기 전에 서지 않는다').toEqual([UNSHAPED]);

  ChatResult.sync('s', [question, executeSql('x1', UNSHAPED), executeSql('x2', UNSHAPED_2)], 'wf-a');
  ChatResult.sync('s', [question, executeSql('x1', UNSHAPED), executeSql('x2', UNSHAPED_2), answer], null);

  expect(steps().map((t) => t.sql), '과정 SQL 탭은 회차에 하나').toEqual([UNSHAPED, UNSHAPED_2]);
  expect(steps().every((t) => t.kept && t.workflowId === 'wf-a')).toBe(true);
});

test('과정 탭은 도구 이름이 아니라 호출이 든 문장으로 선다 — 이름이 무엇이든 문장이 있으면 서고, 없으면 서지 않는다', () => {
  const call = (id: string, name: string, sql?: string): Row =>
    ({ key: id, workflowId: 'wf-a', entry: { type: 'toolCall', id, name, state: 'ok', ...(sql ? { sql } : {}) } as Entry });
  const calls = [question, call('r1', 'RunStatement', UNSHAPED), call('r2', 'sql.execute')];

  ChatResult.sync('s', calls, 'wf-a');
  ChatResult.sync('s', [...calls, answer], null);

  expect(steps().map((t) => t.sql)).toEqual([UNSHAPED]);
});
