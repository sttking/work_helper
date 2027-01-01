// Purpose: incident — 2026-12-13 (#10206 UX-1213-04), 첫 SQL 이 Guard Rule 에 막히고 다시 쓴 SQL 로 답한 질문의 데이터 상자가 「표 2개」라
// 했는데, 열면 표는 「답의 표」 하나뿐이고 막힌 조회는 「중간 조회」 안에 접혀 있어 표가 사라진 것처럼 읽혔다. 상자의 표 수는 실행된 항목만
// 세고, 막히거나 실패한 조회는 따로 적는다.
// web_quvi data-box-not-run-queries.test.mjs 를 옮긴 것 — 항목은 도구 호출의 표 머리이고, 오류로 끝난 답은 마지막 답 글 없이 끝난 턴이다.
import { cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import type { Row } from '../reducer';
import type { TableHead } from '../types';
import { turnsOf } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { DataBoxes } from './result-box';
import { ChatState } from './state';

const ok = (n: number): TableHead => ({ columns: [{ name: 'a' }], rowCount: 2, sql: `SELECT ${n}` });
const refused = (n: number): TableHead => ({ columns: [], sql: `SELECT ${n}`, error: 'guard_rule_refused: The statement was not run.' });

function meta(items: TableHead[], { sqlSteps = true, status = 'completed' }: { sqlSteps?: boolean; status?: 'completed' | 'error' } = {}) {
  SqlTabs.reset();
  ChatState.policy = { sqlEditor: sqlSteps, sqlSteps, resultExport: sqlSteps };
  const rows: Row[] = [
    { key: 'u1', workflowId: 'wf', entry: { type: 'userMessage', id: 'u1', text: 'q' } },
    { key: 'tc1', workflowId: 'wf', entry: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok', tables: items } },
  ];
  if (status === 'completed') rows.push({ key: 'a1', workflowId: 'wf', entry: { type: 'agentMessage', id: 'a1', text: '답', phase: 'final' } });
  const { container } = render(<DataBoxes turn={turnsOf(rows, null).get('wf')!} />);
  const text = container.querySelector('.result-box__meta')!.textContent;
  cleanup();
  return text;
}

beforeEach(() => SqlTabs.reset());
afterEach(cleanup);

test('Guard Rule 에 막힌 조회는 표 수에 들지 않고 따로 적힌다', () => {
  expect(meta([refused(0), ok(1)])).toBe('chat_conversation.resultBox.answerRows 2 · chat_conversation.resultBox.notRun 1');
});

test('모든 조회가 막힌 답의 상자는 표 0개라 하지 않는다', () => {
  expect(meta([refused(0), refused(1)])).toBe('chat_conversation.resultBox.notRun 2');
  expect(meta([refused(0)], { status: 'error' })).toBe('chat_conversation.resultBox.notRun 1');
});

test('한 답의 SQL 을 다 보지 못하는 사람에게는 막힌 조회의 탭이 서지 않아 세지 않는다', () => {
  expect(meta([refused(0), ok(1)], { sqlSteps: false })).toBe('chat_conversation.resultBox.answerRows 2');
});
