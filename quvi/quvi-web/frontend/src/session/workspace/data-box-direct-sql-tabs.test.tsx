// Purpose: invariant — Orchestrator 가 직접 돌린 SQL 의 과정 탭은 답이 와도 남고, 그 답의 데이터 상자가 그 탭으로 간다. 상자가 탭으로 가는
// 하나뿐인 손잡이라, 답에 항목이 없어도 상자가 서고(누르면 마지막 탭으로) 항목이 있으면 그 탭들을 표 수와 따로 센다.
// Rule: CW-C17
// web_quvi data-box-direct-sql-tabs.test.mjs 를 옮긴 것 — 답은 대화의 줄(`Row[]`)로 온다. 직접 실행한 SQL 은 도는 턴의 ExecuteSql 도구
// 호출이 든 문장이고, 항목은 도구 호출의 표 머리다. quring에는 위임한 답의 좌표가 따로 없어(항목은 늘 그 턴의 것이다) 상자가 가는
// 자리는 그 턴의 마지막 성공 항목이다.
import { cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import type { Row } from '../reducer';
import type { Entry, TableHead } from '../types';
import { ChatResult, turnsOf } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { eventBus } from './event-bus';
import { DataBoxes, dataBoxFor } from './result-box';
import { applySurfacePolicy } from './state';

const row = (workflowId: string, entry: Entry): Row => ({ key: entry.id as string, workflowId, entry });
const ask = (workflowId: string, question: string): Row => row(workflowId, { type: 'userMessage', id: `u-${workflowId}`, text: question });
const executeSql = (workflowId: string, id: string, sql: string): Row =>
  row(workflowId, { type: 'toolCall', id, name: 'sql.execute', state: 'ok', sql } as Entry);
const askData = (workflowId: string, tables: TableHead[]): Row =>
  row(workflowId, { type: 'toolCall', id: `ad-${workflowId}`, name: 'AskData', state: 'ok', tables });
const answer = (workflowId: string): Row => row(workflowId, { type: 'agentMessage', id: `a-${workflowId}`, text: '답', phase: 'final' });
const ok = (n: number): TableHead => ({ columns: [{ name: 'a' }], rowCount: 2, sql: `SELECT ${n}` });

let opened: unknown[];
let activated: number[];

/** 이 화면에서 돈 턴이 끝났다 — 도는 동안 한 번, 끝난 뒤 한 번 대화의 줄을 받는다. */
function arrive(workflowId: string, running: Row[], done: Row[]) {
  ChatResult.sync('s', running, workflowId);
  ChatResult.sync('s', [...running, ...done], null);
  return ChatResult.turns.get(workflowId)!;
}

const meta = (container: HTMLElement) => container.querySelector('.result-box__meta')!.textContent;

beforeEach(() => {
  eventBus.reset();
  SqlTabs.reset();
  ChatResult.reset();
  ChatResult.init();
  applySurfacePolicy(true);
  opened = [];
  activated = [];
  eventBus.on('chat:open-result-tab', (payload) => opened.push(payload));
  // 패널을 올리는 일은 화면이 있어야 한다 — 상자가 어느 탭으로 가는지만 본다.
  vi.spyOn(SqlTabs, 'activate').mockImplementation((id) => { activated.push(id); return true; });
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

test('항목 없이 직접 돌린 SQL 탭만 남은 답에도 상자가 서고, 누르면 그 turn 의 남은 탭으로 간다', () => {
  const turn = arrive('only',
    [ask('only', '취소 건수'), executeSql('only', 'x1', 'SELECT 1'), executeSql('only', 'x2', 'SELECT 2')],
    [answer('only')]);

  const { container } = render(<DataBoxes turn={turn} />);

  expect(container.querySelector('.result-box'), '데이터 상자가 선다').not.toBeNull();
  expect(meta(container)).toBe('chat_conversation.resultBox.directRuns 2');
  fireEvent.click(container.querySelector('.result-box')!);
  expect(opened).toEqual([{ workflowId: 'only', index: null, kept: true }]);
  expect(activated, '그 turn 의 마지막 남은 탭으로 간다').toEqual([SqlTabs.tabs.at(-1)!.id]);
});

test('항목이 있는 답의 상자는 직접 돌린 SQL 탭을 표 수와 따로 세고, 누르면 여전히 마지막 성공 항목으로 간다', () => {
  const turn = arrive('mixed',
    [ask('mixed', 'q'), executeSql('mixed', 'x9', 'SELECT 9')],
    [askData('mixed', [ok(0), ok(1)]), answer('mixed')]);

  const { container } = render(<DataBoxes turn={turn} />);

  // 표 수는 다시 연 대화에서도 같고, 직접 실행한 SQL 은 따로 센다.
  expect(meta(container)).toBe('chat_conversation.resultBox.answerRows 2 · chat_db.dbSqlTabs.midQueries 1 · chat_conversation.resultBox.directRuns 1');
  fireEvent.click(container.querySelector('.result-box')!);
  expect(opened).toEqual([{ workflowId: 'mixed', index: 1 }]);
});

test('남은 탭이 없는 답(다시 연 대화)에는 항목이 없으면 상자가 서지 않는다', () => {
  arrive('other-turn', [ask('other-turn', 'q'), executeSql('other-turn', 'x1', 'SELECT 1')], [answer('other-turn')]);
  // 다시 연 대화의 답 — 이 화면에서 돌지 않았으니 직접 실행한 SQL 의 탭이 없다.
  const gone = turnsOf([ask('gone', 'q'), executeSql('gone', 'x5', 'SELECT 5'), answer('gone')], null).get('gone')!;

  expect(dataBoxFor(gone)).toBeNull();
  const { container } = render(<DataBoxes turn={gone} />);
  expect(container.querySelector('.result-box')).toBeNull();
});
