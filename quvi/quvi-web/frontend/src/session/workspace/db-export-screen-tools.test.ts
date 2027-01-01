// Purpose: invariant — 데이터 패널의 내려받기는 본문의 주인마다 quvi-data 의 화면 도구 하나로 파일을 받는다: 편집기 결과는 실행했던 문장으로
// ExportQuery, 답의 항목은 그 항목의 자리(Workflow·도구 호출·표 자리)로 ExportAnswerItem 이다 — 화면은 quvi-data 의 좌표도 QUVI 로그인 링크도 보내지 않는다. 항목의 링크
// (`downloads`)는 그 도구가 없는 quvi(`data.notFound`)에서만 연다. 거절은 quvi-data 가 쓴 글 그대로 보인다.
// web_quvi db-export.js 의 갈래를 옮긴 것.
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
import { DataError, screenFile } from './data-api';
import { DbExport } from './db-export';
import { DbTableView } from './db-table-view';
import { ChatState } from './state';

const saved: string[] = [];

beforeEach(() => {
  vi.clearAllMocks();
  saved.length = 0;
  DbExport.running = false;
  DbExport.answerToolAbsent = false;
  ChatState.currentSessionId = 'abc';
  URL.createObjectURL = () => 'blob:x';
  URL.revokeObjectURL = () => {};
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
    saved.push(this.download);
  });
  vi.mocked(screenFile).mockResolvedValue({ blob: new Blob(['a']), filename: 'file.csv' });
  DbTableView.querySql = null;
  DbTableView.resultRef = null;
});

test('편집기 결과는 실행했던 문장으로 ExportQuery 로 받는다 — 소스를 싣지 않는다', async () => {
  DbTableView.querySql = 'SELECT 1';

  await DbExport.download('csv');

  expect(vi.mocked(screenFile)).toHaveBeenCalledWith('abc', 'export.sql', { sql: 'SELECT 1', format: 'csv' });
});

test('답의 항목은 그 자리로 ExportAnswerItem 으로 받는다 — quvi 좌표도 링크도 보내지 않는다', async () => {
  const open = vi.spyOn(window, 'open').mockReturnValue(null);
  DbTableView.resultRef = { workflowId: 'wf-1', node: 'call-3', table: 1, downloads: { csv: 'https://quvi/files/rows/x' } };

  await DbExport.download('csv');

  expect(vi.mocked(screenFile)).toHaveBeenCalledWith('abc', 'export.answer-item', { node: 'call-3', table: 1, format: 'csv' },
    'wf-1');
  expect(open).not.toHaveBeenCalled();
  expect(saved).toEqual(['file.csv']);
});

test('그 도구가 없는 quvi 면 항목의 링크로 열고, 그 뒤로는 링크가 있는 형식만 낸다', async () => {
  const open = vi.spyOn(window, 'open').mockReturnValue(null);
  vi.mocked(screenFile).mockRejectedValue(new DataError('data.notFound', 'this data server has no such tool'));
  DbTableView.resultRef = { workflowId: 'wf-1', node: 'call-3', table: 0, downloads: { csv: 'https://quvi/files/rows/x' } };

  await DbExport.download('csv');

  expect(open).toHaveBeenCalledWith('https://quvi/files/rows/x', '_blank', 'noopener');
  expect(DbExport.formats().map((f) => f.format)).toEqual(['csv']);
  await DbExport.download('csv');
  expect(vi.mocked(screenFile), '없다고 들은 도구는 다시 부르지 않는다').toHaveBeenCalledTimes(1);
});

test('quvi 의 거절은 그 글 그대로 보이고 링크로 내려가지 않는다', async () => {
  const open = vi.spyOn(window, 'open').mockReturnValue(null);
  vi.mocked(screenFile).mockRejectedValue(new DataError('data.refused', 'Access Rule 때문에 이 데이터를 조회할 수 없습니다.'));
  DbTableView.resultRef = { workflowId: 'wf-1', node: 'call-3', table: 0, downloads: { csv: 'https://quvi/files/rows/x' } };

  await DbExport.download('csv');

  expect(vi.mocked(showAlert)).toHaveBeenCalledWith('Access Rule 때문에 이 데이터를 조회할 수 없습니다.', 'error');
  expect(open).not.toHaveBeenCalled();
  expect(saved).toEqual([]);
});
