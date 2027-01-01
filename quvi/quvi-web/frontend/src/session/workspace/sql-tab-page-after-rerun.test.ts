// Purpose: incident — 2026-11-01 (#2659) 답의 탭에서 저장된 결과의 page 를 받는 사이 편집기에서 문장을 고쳐 다시 돌리면,
// 늦게 온 page 가 새 실행 결과를 덮거나 그 결과에 행을 붙였다. 고친 문장 아래에 옛 답의 행이 떴다.
// web_quvi sql-tab-page-after-rerun.test.mjs 를 옮긴 것.
import { beforeEach, expect, test, vi } from 'vitest';
import type { GridColumn } from '../data/result-page';
import { SqlTabs } from './db-sql-tabs';
import { DbSqlPane, type QueryResult } from './db-sql-pane';

let editorSql: string | null = null;

const col = (name: string): GridColumn => ({ name, dataType: '', numeric: false, groupDigits: false, comment: '' });

/** 부른 순서대로 쌓이고, 테스트가 원하는 때에 page 를 돌려준다. */
function pendingPages() {
  const calls: { offset: number; resolve: (page: QueryResult) => void }[] = [];
  const fetchPage = (offset: number) => new Promise<QueryResult>((resolve) => calls.push({ offset, resolve }));
  return { calls, fetchPage };
}

function storedAnswerTab(fetchPage: (offset: number) => Promise<QueryResult>) {
  SqlTabs.openItems({
    workflowId: 'wf',
    items: [{ workflowId: 'wf', index: 0, question: 'q', sql: 'SELECT 1', primary: true, stored: true, fetchPage }],
    activate: false,
  });
  const tab = SqlTabs.tabs.find((t) => t.kind === 'answer')!;
  SqlTabs.activeId = tab.id;
  return tab;
}

const storedPage = (...rows: string[]): QueryResult => ({ columns: [col('a')], rows: rows.map((v) => [v]), totalRows: 10 });

beforeEach(() => {
  SqlTabs.reset();
  editorSql = null;
  vi.spyOn(DbSqlPane, 'readSql').mockImplementation(() => editorSql ?? SqlTabs.active()?.sql ?? '');
});

test('첫 page 를 받는 사이 고친 문장을 다시 돌리면 늦게 온 page 는 새 실행 결과를 덮지 않는다', async () => {
  const pages = pendingPages();
  const tab = storedAnswerTab(pages.fetchPage);
  const loading = SqlTabs.loadFirstRows(tab);
  expect(pages.calls.length).toBe(1);

  editorSql = 'SELECT 2';
  const rerun: QueryResult = { columns: [col('b')], rows: [['new']] };
  SqlTabs.captureOutcome('SELECT 2', { result: rerun });
  pages.calls[0].resolve(storedPage('old'));
  await loading;

  expect(tab.result, '탭은 방금 돌린 결과를 든다').toBe(rerun);
  expect(tab.result!.rows).toEqual([['new']]);
  expect(tab.sqlChanged).toBe(true);
});

test('다음 page 를 받는 사이 다시 돌리면 그 page 의 행은 새 실행 결과에 붙지 않는다', async () => {
  const pages = pendingPages();
  const tab = storedAnswerTab(pages.fetchPage);
  const loading = SqlTabs.loadFirstRows(tab);
  pages.calls[0].resolve(storedPage('old1'));
  await loading;
  expect(tab.result!.rows, '고치기 전에는 받은 page 가 탭에 선다').toEqual([['old1']]);

  const more = SqlTabs.loadMoreRows(tab);
  expect(pages.calls[1].offset).toBe(1);
  editorSql = 'SELECT 2';
  const rerun: QueryResult = { columns: [col('b')], rows: [['new']] };
  SqlTabs.captureOutcome('SELECT 2', { result: rerun });
  pages.calls[1].resolve(storedPage('old2'));

  expect((await more).rows, '본문에도 붙일 행이 없다').toEqual([]);
  expect(tab.result!.rows).toEqual([['new']]);
});
