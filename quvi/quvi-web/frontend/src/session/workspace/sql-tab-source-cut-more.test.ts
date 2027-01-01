// Purpose: invariant — 답의 탭은 다음 page 가 있는지를 page 응답의 hasMore 로 안다. 소스가 앞 행만 준 항목은 rowCount 가
// 받은 행 수라, 받은 행 끝에서도 끝까지 내리면 그 뒤 page 를 받고 마지막 page 가 더 없다고 할 때 멈춘다.
// web_quvi sql-tab-source-cut-more.test.mjs 를 옮긴 것 — 본문(DbTableView)은 상태라 표 DOM 을 흉내 낼 것이 없다.
import { beforeEach, expect, test } from 'vitest';
import type { GridColumn } from '../data/result-page';
import { SqlTabs } from './db-sql-tabs';
import type { QueryResult } from './db-sql-pane';
import { DbTableView } from './db-table-view';

const col = (name: string): GridColumn => ({ name, dataType: '', numeric: false, groupDigits: false, comment: '' });

function answerTab(pages: QueryResult[]) {
  const offsets: number[] = [];
  const fetchPage = async (offset: number) => {
    offsets.push(offset);
    return pages.shift()!;
  };
  SqlTabs.openItems({
    workflowId: 'wf',
    items: [{ workflowId: 'wf', index: 0, question: 'q', sql: 'SELECT 1', primary: true, stored: true, fetchPage }],
    activate: false,
  });
  const tab = SqlTabs.tabs.find((t) => t.kind === 'answer')!;
  SqlTabs.activeId = tab.id;
  return { tab, offsets };
}

const page = (rows: number[], totalRows: number, hasMore: boolean): QueryResult =>
  ({ columns: [col('a')], rows: rows.map((v) => [v]), totalRows, hasMore });

beforeEach(() => SqlTabs.reset());

test('소스가 끊은 항목은 받은 행 끝에서도 다음 page 를 받고, 마지막 page 가 더 없다고 하면 멈춘다', async () => {
  const { tab, offsets } = answerTab([page([0, 1], 2, true), page([2, 3, 4], 2, false)]);

  await SqlTabs.loadFirstRows(tab);
  expect(DbTableView.loadedRows).toBe(2);
  expect(DbTableView.hasMore, '받은 행 수가 rowCount 에 이르러도 뒤에 더 있다').toBe(true);

  await DbTableView.loadMore();
  expect(offsets).toEqual([0, 2]);
  expect(DbTableView.loadedRows).toBe(5);
  expect(DbTableView.hasMore).toBe(false);
  expect(tab.result!.hasMore, '탭을 다시 열어도 마지막 page 의 판정을 쓴다').toBe(false);
});

test('소스가 끊은 항목은 받은 행 수를 전체 행 수로 보이지 않는다', async () => {
  const { tab } = answerTab([page([0, 1], 2, true)]);

  await SqlTabs.loadFirstRows(tab);

  expect(DbTableView.totalRows).toBeNull();
});

test('끊기지 않은 항목은 전체 행 수를 그대로 들고 hasMore 가 없으면 더 받지 않는다', async () => {
  const { tab, offsets } = answerTab([page([0, 1], 2, false)]);

  await SqlTabs.loadFirstRows(tab);
  await DbTableView.loadMore();

  expect(DbTableView.totalRows).toBe(2);
  expect(DbTableView.hasMore).toBe(false);
  expect(offsets).toEqual([0]);
});
