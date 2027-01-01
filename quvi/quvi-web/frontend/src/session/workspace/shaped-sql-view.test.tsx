// Purpose: invariant — 권한 적용본 보기는 편집기가 서는 자리(SQL 하한선 위)에서만 서고, 편집기 문장을 중계 호출 하나로 받아 읽기 전용으로
// 보이며, 이 배포가 도구를 내주지 않으면(`data.notFound`) 버튼이 페이지가 사는 동안 사라진다. 거절은 그 사유 그대로 상태줄에 선다.
// Rule: CW-C16
// web_quvi 의 db-sql-pane.js·db-shaped-sql.js 가 하던 일을 옮긴 것 — 소스 고르기가 없어 요청에 소스가 실리지 않는다. 문장과 규칙을 그리는 것은
// quvi-data 가 낸 화면(ui://)이다 — 그 화면의 시험은 shaped-sql-screen.test.ts.
import { act, cleanup, fireEvent, render, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { t } from '../../i18n';
import { resultPages } from '../../screen/results';
import { DbSqlPane } from './db-sql-pane';
import { ShapedSql } from './db-shaped-sql';
import { eventBus } from './event-bus';
import { ChatState, applySurfacePolicy } from './state';
import { WorkspacePanel } from './WorkspacePanel';

vi.mock('../../auth/token', () => ({ authFetch: (url: string, init?: RequestInit) => globalThis.fetch(url, init) }));
const { readUiResource, handUiResource } = vi.hoisted(() => ({ readUiResource: vi.fn(), handUiResource: vi.fn() }));
vi.mock('../../host/uiResource', () => ({ readUiResource, handUiResource }));

const SQL = 'SELECT n FROM assets';
const SHAPED = "SELECT n FROM (SELECT * FROM assets WHERE (branch_cd IN ('B01'))) assets WHERE x = :ph";

const SCREEN = 'ui://acme-data/shaped-sql';
const ok = (result: unknown, resourceUri: string | null = SCREEN) =>
  new Response(JSON.stringify({ result, ...(resourceUri ? { resourceUri } : {}) }), { status: 200 });
const refused = (status: number, code: string, message: string) => new Response(JSON.stringify({ code, message }), { status });

const button = () => document.getElementById('dbSqlShapedBtn')!;
const box = () => document.getElementById('dbShapedSql');
/** 버튼이 눈에 보이는가 — 자기나 묶음(#dbSqlActions)이 숨겨져 있으면 아니다. */
const shown = () => button().closest('[hidden]') === null;
const status = () => document.getElementById('dbSqlStatus')!.textContent;

let fetchMock: ReturnType<typeof vi.fn>;

beforeEach(() => {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  readUiResource.mockReset();
  handUiResource.mockReset().mockResolvedValue('/api/canvas-frames/t1');
  readUiResource.mockResolvedValue({ uri: SCREEN, mimeType: 'text/html;profile=mcp-app', html: '<html><body>shaped</body></html>' });
  eventBus.reset();
  DbSqlPane.reset();
  ShapedSql.reset();
  ChatState.currentSessionId = 's1';
  vi.spyOn(DbSqlPane, 'readSql').mockReturnValue(SQL);
  fetchMock = vi.fn(async () => ok({ sql: SHAPED, accessApplied: true, placeholders: [':ph'],
    rules: [{ table: 'assets', semanticTable: 'Assets', type: 'where', description: 'own branch only' }] }));
  vi.stubGlobal('fetch', fetchMock);
  DbSqlPane.init();
  ShapedSql.init();
  applySurfacePolicy(true);
  render(<WorkspacePanel />);
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('버튼은 편집기가 서는 자리에만 선다 — SQL 하한선 아래이거나 돌릴 수 없는 탭이면 없다', () => {
  expect(shown()).toBe(true);

  act(() => applySurfacePolicy(false));
  expect(shown(), '하한선 아래').toBe(false);

  act(() => applySurfacePolicy(true));
  act(() => DbSqlPane.setRunnable(false));
  expect(shown(), '돌릴 수 없는 탭').toBe(false);
});

test('하한선 아래로 내려가면 떠 있던 문장도 걷힌다', async () => {
  fireEvent.click(button());
  await waitFor(() => expect(box()).not.toBeNull());

  act(() => applySurfacePolicy(false));

  expect(box()).toBeNull();
});

test('누르면 편집기 문장만 중계 호출로 보내고, 그 도구가 밝힌 화면을 읽어 샌드박스 틀에 띄운다', async () => {
  DbSqlPane.workflowOf = () => 'wf-1';

  fireEvent.click(button());
  await waitFor(() => expect(box()!.querySelector('iframe')).not.toBeNull());

  const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
  expect(url).toBe('/api/sessions/s1/screen/sql.shaped');
  expect(init.method).toBe('POST');
  expect(JSON.parse(init.body as string)).toEqual({ arguments: { sql: SQL }, workflowId: 'wf-1' });
  expect(readUiResource).toHaveBeenCalledWith('s1', SCREEN);
  const frame = box()!.querySelector('iframe')!;
  frame.getBoundingClientRect = () => ({ top: 0, bottom: 200, height: 200 }) as DOMRect;
  expect(resultPages().seen, '보이스가 읽고 단추를 표시하는 결과다').toEqual([{ name: t('chat_page.data.shapedSql'), frame }]);
  expect(frame.getAttribute('sandbox'), '화면은 오리진 없이 스크립트만').toBe('allow-scripts');
  expect(frame.getAttribute('src')).toBe('/api/canvas-frames/t1');
  expect(handUiResource).toHaveBeenCalledWith('s1', expect.stringContaining('<body>shaped</body>'));
  expect(box()!.querySelector('[contenteditable]'), '고칠 수 없다').toBeNull();
});

test('quvi-data 가 결과의 화면을 밝히지 않은 배포는 그릴 곳이 없다고 말하고 버튼은 페이지가 사는 동안 사라진다', async () => {
  fetchMock.mockResolvedValueOnce(ok({ sql: SQL, accessApplied: false, placeholders: [], rules: [] }, null));

  fireEvent.click(button());

  await waitFor(() => expect(shown()).toBe(false));
  expect(status()).toBe(t('chat_db.shapedSql.unavailable'));
  expect(box()).toBeNull();
});

test('닫기와 다른 탭으로의 이동은 칸을 걷는다', async () => {
  fireEvent.click(button());
  await waitFor(() => expect(box()).not.toBeNull());
  fireEvent.click(box()!.querySelector('.shaped-close')!);
  expect(box()).toBeNull();

  fireEvent.click(button());
  await waitFor(() => expect(box()).not.toBeNull());
  act(() => eventBus.emit('db:body-owner', { kind: 'adhoc' }));
  expect(box()).toBeNull();
});

test('기다리는 사이 다른 탭으로 옮겨 가면 늦게 온 문장은 버린다', async () => {
  let release!: (res: Response) => void;
  fetchMock.mockImplementationOnce(() => new Promise<Response>((resolve) => { release = resolve; }));
  fireEvent.click(button());

  act(() => eventBus.emit('db:body-owner', { kind: 'adhoc' }));
  await act(async () => release(ok({ sql: SHAPED, accessApplied: true, placeholders: [], rules: [] })));

  expect(box()).toBeNull();
});

test('빈 편집기는 부르지 않고 SQL 을 쓰라고 말한다', () => {
  vi.mocked(DbSqlPane.readSql).mockReturnValue('');

  fireEvent.click(button());

  expect(fetchMock).not.toHaveBeenCalled();
  expect(status()).toBe(t('chat_db.dbSqlPane.enterSql'));
});

test('data.notFound 면 이 배포는 도구를 내주지 않는다고 말하고 버튼은 페이지가 사는 동안 사라진다', async () => {
  fetchMock.mockResolvedValueOnce(refused(404, 'data.notFound', 'no such tool'));

  fireEvent.click(button());

  await waitFor(() => expect(shown()).toBe(false));
  expect(status()).toBe(t('chat_db.shapedSql.unavailable'));
  act(() => DbSqlPane.setRunnable(false));
  act(() => DbSqlPane.setRunnable(true));
  act(() => applySurfacePolicy(true));
  expect(shown(), '다시 그려도 돌아오지 않는다').toBe(false);
});

test('quvi 의 거절은 그 사유 그대로 상태줄에 서고 버튼은 남는다', async () => {
  fetchMock.mockResolvedValueOnce(refused(403, 'data.refused', 'Only SELECT is allowed.'));

  fireEvent.click(button());

  await waitFor(() => expect(status()).toBe('Only SELECT is allowed.'));
  expect(document.getElementById('dbSqlStatus')!.classList.contains('is-error')).toBe(true);
  expect(box()).toBeNull();
  expect(shown()).toBe(true);
});

test('quvi 가 사유를 주지 못한 실패(연결 끊김)는 만들지 못했다고만 말한다', async () => {
  fetchMock.mockRejectedValueOnce(new TypeError('network down'));

  fireEvent.click(button());

  await waitFor(() => expect(status()).toBe(t('chat_db.shapedSql.failed')));
  expect(shown()).toBe(true);
});
