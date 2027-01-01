// Purpose: incident — 2026-12-10 (#9860 UX-1210-32), 한 답의 실패한 중간 조회 둘 중 하나는 Guard Rule 거절이고 다른 하나는
// Semantic Layer 밖 테이블 거절이었는데, 데이터 판에서 둘 다 같은 「실행하지 못했습니다」로만 서서 둘 다 규칙 탓으로 읽혔다.
// 실패는 까닭이 아니라 query_result_status 로 가리고, 실패한 항목마다 까닭의 종류가 「중간 조회」 메뉴와 본문 제목에 선다.
// web_quvi sql-tab-failed-mid-query-kind.test.mjs 를 옮긴 것 — 항목은 도구 호출의 표 머리이고, 실패는 머리의 `error`(`code: 원문`)다.
// 메뉴와 본문은 상태(SqlTabs.midsMenu·DbTableView.body)로 보고 화면(React)은 그것을 그대로 그린다.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join(' '),
}));

import type { Row } from '../reducer';
import type { TableHead } from '../types';
import type { CtxMenuItem } from '../data/CtxMenu';
import { ChatResult, turnsOf } from './chat-result';
import { SqlTabs, type Tab } from './db-sql-tabs';
import { DbTableView } from './db-table-view';
import { ChatState } from './state';

const item = (n: number, { code, status = 'error' }: { code?: string; status?: 'error' | 'success' } = {}): TableHead => (status === 'error'
  ? { columns: [], sql: `SELECT ${n}`, error: `${code === undefined ? '' : `${code}: `}The statement was not run.` }
  : { columns: [{ name: 'a' }], rowCount: 3, sql: `SELECT ${n}` });

function openAnswer(items: TableHead[]): Tab[] {
  SqlTabs.reset();
  ChatState.policy = { sqlEditor: true, sqlSteps: true, resultExport: true };
  const rows: Row[] = [
    { key: 'u1', workflowId: 'wf', entry: { type: 'userMessage', id: 'u1', text: '지역별 매출' } },
    { key: 'tc1', workflowId: 'wf', entry: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok', tables: items } },
    { key: 'a1', workflowId: 'wf', entry: { type: 'agentMessage', id: 'a1', text: '답', phase: 'final' } },
  ];
  ChatResult.show(turnsOf(rows, null).get('wf')!);
  const cell = SqlTabs.rowOf(SqlTabs.tabs).find((c) => 'mids' in c)!;
  return (cell as { mids: Tab[] }).mids;
}

function menuLabels(mids: Tab[]): string[] {
  SqlTabs.openMidsMenu({ left: 0, bottom: 0 }, mids);
  return SqlTabs.midsMenu!.items.filter((i): i is CtxMenuItem => !('separator' in i)).map((i) => i.label);
}

beforeEach(() => SqlTabs.reset());

test('실패한 중간 조회마다 메뉴 항목에 까닭의 종류가 서고, 까닭이 다르면 다르게 선다', () => {
  const mids = openAnswer([
    item(0, { code: 'guard_rule_refused' }),
    item(1, { code: 'unknown_table' }),
    item(2, { status: 'success' }),
    item(3, { status: 'success' }),
  ]);

  expect(menuLabels(mids)).toEqual([
    'chat_db.dbSqlTabs.midQuery 1 · chat_conversation.result.failure.guardRule',
    'chat_db.dbSqlTabs.midQuery 2 · chat_conversation.result.failure.outsideSemanticLayer',
    'chat_db.dbSqlTabs.midQuery 3',
    'chat_db.dbSqlTabs.closeMidQueries',
  ]);
});

test('표에 없는 까닭이나 까닭을 싣기 전의 답도 실패로 선다', () => {
  const mids = openAnswer([
    item(0, { code: 'compile_failed' }),
    item(1),
    item(2, { status: 'success' }),
  ]);

  expect(menuLabels(mids)).toEqual([
    'chat_db.dbSqlTabs.midQuery 1 · chat_conversation.result.failure.other',
    'chat_db.dbSqlTabs.midQuery 2 · chat_conversation.result.failure.other',
    'chat_db.dbSqlTabs.closeMidQueries',
  ]);
});

test('실패한 항목의 본문 제목에 까닭의 종류가 서고, 다시 돌린 결말에는 남지 않는다', () => {
  const [refused] = openAnswer([item(0, { code: 'guard_rule_refused' }), item(1, { status: 'success' })]);

  DbTableView.showQueryError(refused.error!, refused.failure);
  expect(DbTableView.body).toMatchObject({
    kind: 'error', title: 'chat_db.dbTableView.runFailed · chat_conversation.result.failure.guardRule',
  });

  SqlTabs.loadOutcome(refused, 'SELECT 0', { error: 'syntax error' });
  expect(refused.failure).toBe('');
});
