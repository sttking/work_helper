// Purpose: incident — 2026-12-10 (#9860 UX-1210-35), 답이 오류로 끝났는데 「이렇게 이해했어요」 줄과 「표 2개」 상자가 서고 패널의 첫 탭이
// 「답의 표」라, 실패한 답이 표를 낸 것처럼 읽혔고 다시 물어야 하는지도 화면이 말하지 않았다. 오류로 끝난 답의 표는 「멈추기 전」 조회로
// 서고(상자·탭), 답의 읽기 줄과 카드 안의 표는 서지 않으며, 방금 받은 답에는 같은 발화를 다시 보내는 단추가 선다.
// web_quvi chat-stopped-answer-not-answer-table.test.mjs 가운데 작업 공간의 것(상자·탭)을 옮긴 것 — 오류로 끝난 답은 마지막 답 글 없이
// 끝난 턴이다. 답 카드의 것(읽기 줄·카드 안의 표·다시 묻는 띠)은 이 모듈 밖이라 옮기지 않았다.
import { cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import type { Row } from '../reducer';
import type { TableHead } from '../types';
import { ChatResult, turnsOf } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { DataBoxes } from './result-box';
import { ChatState } from './state';

const SENT = '[참고 데이터] 매출\nSELECT 1\n[질문]\n지역별 매출 상위 5건';

const item = (n: number, rows: number): TableHead => ({
  columns: [{ name: 'a' }], rowCount: rows, sql: `SELECT ${n}`, queryBreakdown: { metrics: [{ label: '매출' }] },
});

function renderAnswer(status: 'completed' | 'error') {
  SqlTabs.reset();
  ChatState.policy = { sqlEditor: true, sqlSteps: true, resultExport: true };
  const rows: Row[] = [
    { key: 'u1', workflowId: 'wf', entry: { type: 'userMessage', id: 'u1', text: SENT } },
    { key: 'tc1', workflowId: 'wf', entry: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok', tables: [item(0, 3), item(1, 5)] } },
  ];
  if (status === 'completed') {
    rows.push({ key: 'a1', workflowId: 'wf', entry: { type: 'agentMessage', id: 'a1', text: '답입니다.', phase: 'final' } });
  } else {
    rows.push({ key: 'c1', workflowId: 'wf', entry: { type: 'agentMessage', id: 'c1', text: '처리 중 오류가 발생했습니다.', phase: 'commentary' } });
  }
  const turn = turnsOf(rows, null).get('wf')!;
  ChatResult.show(turn);
  return render(<DataBoxes turn={turn} />).container;
}

const primaryTab = () => SqlTabs.tabs.find((t) => t.primary)!;

beforeEach(() => SqlTabs.reset());
afterEach(cleanup);

test('오류로 끝난 답의 상자와 탭은 멈추기 전 조회로 서고 답의 표라 부르지 않는다', () => {
  const card = renderAnswer('error');

  expect(card.querySelector('.result-box__meta')!.textContent).toBe('chat_conversation.resultBox.stoppedFrames 2');
  expect(SqlTabs.labelOf(primaryTab(), { row: true })).toBe(`chat_db.dbSqlTabs.stoppedTableRows ${(5).toLocaleString()}`);
  expect(SqlTabs.labelOf(primaryTab(), { full: true })).toBe('chat_db.dbSqlTabs.stoppedTable');
});

test('끝난 답의 상자와 탭은 표·답의 표로 선다', () => {
  const done = renderAnswer('completed');

  expect(done.querySelector('.result-box__meta')!.textContent).toBe('chat_conversation.resultBox.answerRows 5 · chat_db.dbSqlTabs.midQueries 1');
  expect(SqlTabs.labelOf(primaryTab(), { full: true })).toBe('chat_db.dbSqlTabs.answerTable');
});
