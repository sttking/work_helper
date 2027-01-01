// Purpose: invariant — DB 내려받기는 서버가 확장자 바로 앞에 붙인 `_first<상한>` 표시가 있을 때만 "상한에서 잘렸다" 고 경고한다.
// 파일명 앞부분은 테이블 이름이라 그 안에 `_first` 가 들어 있는 완전한 파일은 잘렸다고 하지 않는다.
// web_quvi db-export-truncated-name.test.mjs 를 옮긴 것 — 파일은 화면 도구(ExportQuery)가 낸 자원을 agent 가 읽어 흘린 것이고, 이름은
// quvi-data 가 적은 그대로다.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../i18n', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../i18n')>()),
  t: (key: string, params?: Record<string, string | number>) => [key, ...Object.values(params ?? {})].join('|'),
}));
vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenFile: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { showAlert } from '../../components/Toast';
import { screenFile } from './data-api';
import { DbExport } from './db-export';
import { DbTableView } from './db-table-view';
import { ChatState } from './state';

let served = '';

beforeEach(() => {
  vi.clearAllMocks();
  DbExport.running = false;
  ChatState.currentSessionId = 'abc';
  URL.createObjectURL = () => 'blob:x';
  URL.revokeObjectURL = () => {};
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
  vi.mocked(screenFile).mockImplementation(async () => ({ blob: new Blob(['a']), filename: served }));
});

const warnings = () => vi.mocked(showAlert).mock.calls.filter((c) => c[1] === 'warning').map((c) => c[0]);

async function exportTable(table: string, filename: string): Promise<void> {
  served = filename;
  DbTableView.querySql = `SELECT * FROM ${table}`;
  DbTableView.resultRef = null;
  await DbExport.download('csv');
}

test('이름에 _first 가 든 테이블의 완전한 파일은 잘렸다고 하지 않는다', async () => {
  await exportTable('user_first_login', 'user_first_login.csv');
  await exportTable('first_orders_first', 'first_orders_first.xlsx');

  expect(warnings()).toEqual([]);
});

test('상한에서 끊긴 파일은 그 파일명과 함께 경고한다', async () => {
  await exportTable('orders', 'orders_first100000.csv');
  await exportTable('user_first_login', 'user_first_login_first100000.xlsx');

  expect(warnings()).toEqual([
    'chat_db.export.truncated|orders_first100000.csv',
    'chat_db.export.truncated|user_first_login_first100000.xlsx',
  ]);
});
