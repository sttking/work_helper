// Purpose: incident — 2026-10-29 (#2551) 편집기 실행이 늦게 오는 사이 다른 탭으로 옮겨 가면, 결과가 도착한 때의 활성 탭에
// 실렸다. 옮겨 간 답 탭이 돌린 탭의 문장·결과를 제 제목 아래 들고 조회 기준 표를 잃었고, 돌린 탭은 옛 결과 그대로였다.
// web_quvi sql-run-outcome-own-tab.test.mjs 를 옮긴 것 — 문장은 quvi-data 의 ExecuteSql 로 돈다(`runSql`).
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  runSql: vi.fn(),
}));

import type { Breakdown } from '../data/breakdown';
import type { GridColumn } from '../data/result-page';
import { runSql, type SqlPage } from './data-api';
import { SqlTabs } from './db-sql-tabs';
import { DbSqlPane } from './db-sql-pane';
import { ChatState } from './state';
import { Workspace } from './workspace';

// 편집기는 활성 탭이 든 문장을 보인다 — 탭에서 친 문장은 테스트가 typed 에 탭 id 로 넣는다.
const typed = new Map<number | null, string>();

/** 보낸 요청은 테스트가 원하는 때에 돌아온다. */
let pending: { resolve: (page: SqlPage) => void; reject: (e: unknown) => void };

const col: GridColumn = { name: 'a', dataType: '', numeric: false, groupDigits: false, comment: '' };
const page = (v: string): SqlPage => ({ columns: [{ name: 'a' }], rows: [[v]] });

function answerTab(workflowId: string) {
  SqlTabs.openItems({
    workflowId,
    items: [{ workflowId, index: 0, stored: false, question: 'q', sql: 'SELECT 1', primary: true }],
    activate: false,
  });
  const tab = SqlTabs.tabs[SqlTabs.tabs.length - 1];
  tab.result = { columns: [col], rows: [['answer']] };
  tab.breakdown = { steps: [] } as unknown as Breakdown;
  return tab;
}

beforeEach(() => {
  vi.restoreAllMocks();
  SqlTabs.reset();
  Workspace.reset();
  Workspace.opened = true;
  ChatState.currentSessionId = 'abc';
  DbSqlPane.running = false;
  DbSqlPane.runnable = true;
  typed.clear();
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => typed.get(SqlTabs.activeId) ?? SqlTabs.active()?.sql ?? '');
  vi.spyOn(console, 'error').mockImplementation(() => {});
  vi.mocked(runSql).mockImplementation(() => new Promise((resolve, reject) => { pending = { resolve, reject }; }));
  SqlTabs.init();
});

test('실행을 기다리는 사이 다른 답 탭으로 옮겨 가면 결과는 돌린 탭에 실리고 옮겨 간 탭은 그대로다', async () => {
  const ran = answerTab('wf-a');
  const other = answerTab('wf-b');
  SqlTabs.activate(ran.id);

  typed.set(ran.id, 'SELECT 2');
  const running = DbSqlPane.run();
  SqlTabs.activate(other.id);
  pending.resolve(page('ran'));
  await running;

  expect(SqlTabs.activeId, '보던 자리는 뺏기지 않는다').toBe(other.id);
  expect(other.sql).toBe('SELECT 1');
  expect(other.result!.rows).toEqual([['answer']]);
  expect(other.breakdown, '옮겨 간 탭은 조회 기준 표를 잃지 않는다').toBeTruthy();
  expect(other.sqlChanged).toBeFalsy();

  expect(ran.sql).toBe('SELECT 2');
  expect(ran.result!.rows).toEqual([['ran']]);
  expect(ran.sqlChanged).toBe(true);
});

test('보낸 뒤 고친 문장은 돌린 탭에 결과가 실려도 남는다', async () => {
  const ran = answerTab('wf-a');
  const other = answerTab('wf-b');
  SqlTabs.activate(ran.id);

  typed.set(ran.id, 'SELECT 2');
  const running = DbSqlPane.run();
  typed.set(ran.id, 'SELECT 3');
  SqlTabs.activate(other.id);
  pending.resolve(page('ran'));
  await running;

  expect(ran.result!.rows).toEqual([['ran']]);
  expect(ran.sql).toBe('SELECT 3');
  expect(ran.dirty).toBe(true);
});

test('거부 사유도 돌린 탭에 실린다', async () => {
  const ran = answerTab('wf-a');
  const other = answerTab('wf-b');
  SqlTabs.activate(ran.id);

  typed.set(ran.id, 'DELETE FROM t');
  const running = DbSqlPane.run();
  SqlTabs.activate(other.id);
  pending.reject(new Error('SELECT only'));
  await running;

  expect(ran.error, '돌린 탭이 사유를 든다').toBeTruthy();
  expect(other.error ?? null).toBeNull();
  expect(other.result!.rows).toEqual([['answer']]);
});

test('돌린 탭을 닫았으면 결과는 새 탭을 얻되 보던 탭은 그대로 선다', async () => {
  const ran = answerTab('wf-a');
  const other = answerTab('wf-b');
  SqlTabs.activate(ran.id);

  typed.set(ran.id, 'SELECT 2');
  const running = DbSqlPane.run();
  SqlTabs.activate(other.id);
  SqlTabs.remove(ran.id);
  pending.resolve(page('ran'));
  await running;

  expect(SqlTabs.activeId).toBe(other.id);
  expect(other.result!.rows).toEqual([['answer']]);
  const landed = SqlTabs.tabs.find((t) => t.kind === 'query');
  expect(landed, '결과가 제 탭을 얻는다').toBeTruthy();
  expect(landed!.sql).toBe('SELECT 2');
  expect(landed!.result!.rows).toEqual([['ran']]);
});

test('옮겨 가지 않았으면 결과는 지금 탭에 그대로 선다', async () => {
  const ran = answerTab('wf-a');
  SqlTabs.activate(ran.id);

  typed.set(ran.id, 'SELECT 2');
  const running = DbSqlPane.run();
  pending.resolve(page('ran'));
  await running;

  expect(SqlTabs.activeId).toBe(ran.id);
  expect(ran.result!.rows).toEqual([['ran']]);
});
