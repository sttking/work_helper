// Purpose: invariant — 데이터 상자는 바로 위 질문을 되풀이하지 않고 답의 표를 그 열 이름과 행 수로 부른다. 어느 질문의 것인지는 툴팁과
// 보이스가 부르는 이름에 남고, 댈 표가 없는 답의 상자는 질문이 이름이다.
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

const QUESTION = '지점별 접수 건수를 보여 줘';
const branches: TableHead = {
  columns: [{ name: '__note_id' }, { name: 'branch_nm', label: '지점' }, { name: 'cnt', label: '접수 건수' }], rowCount: 1200, sql: 'SELECT 1',
};
const middle: TableHead = { columns: [{ name: 'x' }], rowCount: 7, sql: 'SELECT 0' };
const refused: TableHead = { columns: [], sql: 'SELECT 2', error: 'guard_rule_refused: The statement was not run.' };

function box(tables: TableHead[]): HTMLElement {
  const rows: Row[] = [
    { key: 'u1', workflowId: 'wf', entry: { type: 'userMessage', id: 'u1', text: QUESTION } },
    { key: 'tc1', workflowId: 'wf', entry: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok', tables } },
    { key: 'a1', workflowId: 'wf', entry: { type: 'agentMessage', id: 'a1', text: '답', phase: 'final' } },
  ];
  return render(<DataBoxes turn={turnsOf(rows, null).get('wf')!} />).container.querySelector<HTMLElement>('.result-box')!;
}
const title = (el: HTMLElement) => el.querySelector<HTMLElement>('.result-box__title')!;
const meta = (el: HTMLElement) => el.querySelector('.result-box__meta')!.textContent;

beforeEach(() => {
  SqlTabs.reset();
  ChatState.policy = { sqlEditor: true, sqlSteps: true, resultExport: true };
});
afterEach(cleanup);

test('제목은 답의 표의 열 이름이고, 질문은 툴팁과 부르는 이름에 남는다', () => {
  const el = box([middle, branches]);

  expect(title(el).textContent).toBe('지점 · 접수 건수');
  expect(title(el).title).toBe(`지점 · 접수 건수\n${QUESTION}`);
  expect(el.dataset.called).toBe(`지점 · 접수 건수 — ${QUESTION}`);
  expect(meta(el)).toBe(`chat_conversation.resultBox.answerRows ${(1200).toLocaleString()} · chat_db.dbSqlTabs.midQueries 1`);
});

test('앞 행만 받은 표는 그 수를 전체라 하지 않고, 행 수를 모르면 말하지 않는다', () => {
  expect(meta(box([{ ...branches, rowCount: 50, more: true }]))).toBe('chat_conversation.resultBox.answerRowsMore 50');
  cleanup();
  expect(meta(box([{ ...branches, rowCount: undefined }]))).toBe('chat_db.dbSqlTabs.answerTable');
});

test('성공한 조회가 없는 답의 상자는 질문이 이름이다', () => {
  const el = box([refused]);

  expect(title(el).textContent).toBe(QUESTION);
  expect(el.dataset.called).toBe(QUESTION);
});
