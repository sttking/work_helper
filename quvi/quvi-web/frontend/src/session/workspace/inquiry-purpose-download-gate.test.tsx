// Purpose: invariant — 내려받기를 조회로 세는 Universe 에서 답 항목을 파일로 받는 것은 조회다: ExportAnswerItem 으로 받든 그 도구가 없는
// quvi 에서 항목의 링크로 열든, 조회 목적을 고르기 전에는 받지 않고 창을 취소하면 받지 않는다. 받은 뒤에는 선언 대기 건수를 다시
// 읽는다. 편집기 결과의 파일은 묻지 않는다(quvi REST 도 묻지 않는다). 세지 않는 Universe 는 묻지 않고 바로 받는다.
// Rule: IP-I7
// web_quvi db-export.js downloadStored 의 문(beforeOutput·afterOutput)을 옮긴 것.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
  screenFile: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { download } from '../../screen/downloads';
import { act as work } from '../../screen/hands';
import { DataError, screenAnswer, screenCall, screenFile, type ScreenPending } from './data-api';
import { DbExport, EXPORT_ANSWER_ITEM, EXPORT_QUERY } from './db-export';
import { DbTableView } from './db-table-view';
import { InquiryPurpose, type HeldPolicy } from './inquiry-purpose';
import { ScreenAsk } from './screen-ask';
import { ChatState } from './state';
import { UndeclaredInquiries } from './undeclared-inquiries';
import { WorkspacePanel } from './WorkspacePanel';

const OPTIONS = [{ code: 'AUDIT', name: 'Audit', reason: 'NONE' as const }];
const ASK: ScreenPending = {
  id: 'scr-d', message: 'Use the purpose Audit?',
  requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] } }, required: ['choice'] },
  state: 'st', token: 'tk', expiresAt: Date.now() + 60_000,
};
const ITEM = { workflowId: 'turn-1', node: 'node-a', table: 1, downloads: { csv: 'https://quvi.example/dl/1.csv' } };

let policy: HeldPolicy;
let opened: ReturnType<typeof vi.spyOn>;
let declared: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  InquiryPurpose.reset();
  UndeclaredInquiries.reset();
  ChatState.currentSessionId = 's1';
  DbExport.running = false;
  DbExport.answerToolAbsent = false;
  DbTableView.querySql = null;
  DbTableView.resultRef = null;
  URL.createObjectURL = () => 'blob:x';
  URL.revokeObjectURL = () => {};
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
  opened = vi.spyOn(window, 'open').mockReturnValue(null);
  declared = vi.spyOn(UndeclaredInquiries, 'afterOutput');
  vi.mocked(screenFile).mockResolvedValue({ blob: new Blob(['a']), filename: 'file.csv' });
  vi.mocked(screenCall).mockImplementation(async (_s, tool) => {
    if (tool === 'inquiry-purpose-policy') return { result: structuredClone(policy) };
    if (tool === 'inquiry-purpose-choice') return { pending: ASK };
    return { result: {} };
  });
  vi.mocked(screenAnswer).mockImplementation(async (_s, _tool, args) =>
    ({ result: { code: args.code, name: 'Audit', reason: null, oneShot: true } }));
  render(<WorkspacePanel />);
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

async function load(next: Partial<HeldPolicy>) {
  policy = { enabled: true, timing: 'AT_EACH_INQUIRY', allowChange: false, options: OPTIONS, current: null, countOutputs: true, ...next };
  await act(() => InquiryPurpose.recheck());
}

const isOpen = () => screen.queryByTestId('inquiry-purpose-modal') !== null;
const answerItemFiles = () => vi.mocked(screenFile).mock.calls.filter(([, tool]) => tool === EXPORT_ANSWER_ITEM);

async function choose() {
  fireEvent.click(screen.getByTestId('inquiry-purpose-AUDIT'));
  await act(async () => { fireEvent.click(screen.getByTestId('inquiry-purpose-confirm')); });
  await screen.findByTestId('screen-ask-message');
  await act(async () => { fireEvent.click(screen.getByTestId('screen-ask-approve')); });
}

test('답 항목의 파일은 목적을 고르기 전에 받지 않고, 취소하면 받지 않으며, 고른 뒤에 ExportAnswerItem 으로 받는다', async () => {
  await load({});
  DbTableView.resultRef = ITEM;

  let downloading!: ReturnType<typeof DbExport.download>;
  act(() => { downloading = DbExport.download('csv'); });
  expect(isOpen()).toBe(true);
  expect(answerItemFiles()).toHaveLength(0);
  await act(async () => { fireEvent.click(screen.getByTestId('inquiry-purpose-cancel')); });
  await act(() => downloading);
  expect(answerItemFiles()).toHaveLength(0);
  expect(declared).not.toHaveBeenCalled();

  act(() => { downloading = DbExport.download('csv'); });
  await choose();
  await act(() => downloading);
  expect(answerItemFiles()).toEqual([['s1', EXPORT_ANSWER_ITEM, { node: 'node-a', table: 1, format: 'csv' }, 'turn-1']]);
  expect(declared).toHaveBeenCalledTimes(1);
});

test('그 도구가 없는 quvi 에서 항목의 링크로 여는 것도 같은 문을 지난다', async () => {
  await load({});
  DbTableView.resultRef = ITEM;
  DbExport.answerToolAbsent = true;

  let downloading!: ReturnType<typeof DbExport.download>;
  act(() => { downloading = DbExport.download('csv'); });
  expect(isOpen()).toBe(true);
  expect(opened).not.toHaveBeenCalled();
  await choose();
  await act(() => downloading);
  expect(opened).toHaveBeenCalledWith('https://quvi.example/dl/1.csv', '_blank', 'noopener');
  expect(declared).toHaveBeenCalledTimes(1);
});

test('내려받기를 조회로 세지 않는 Universe 는 묻지 않고 바로 받는다', async () => {
  await load({ countOutputs: false });
  DbTableView.resultRef = ITEM;
  DbExport.answerToolAbsent = true;

  // 기다리지 않고 연다 — 누른 손짓 안에서 열어야 새 창이 막히지 않는다.
  void DbExport.download('csv');
  expect(opened).toHaveBeenCalledTimes(1);
  expect(isOpen()).toBe(false);
});

test('편집기 결과의 파일은 조회로 세는 Universe 에서도 묻지 않는다', async () => {
  await load({});
  DbTableView.querySql = 'SELECT * FROM Orders';

  await act(() => DbExport.download('csv'));

  expect(isOpen()).toBe(false);
  expect(vi.mocked(screenFile).mock.calls.map(([, tool]) => tool)).toEqual([EXPORT_QUERY]);
  expect(declared).not.toHaveBeenCalled();
});

// Rule: QAP-C41
test('말로 받은 표도 같은 문을 지난다 — 고르기 전에는 화면이 묻는다고만 답한다', async () => {
  ChatState.policy = { ...ChatState.policy, resultExport: true };
  DbTableView.resultRef = ITEM;
  await load({});

  let asked!: ReturnType<typeof download>;
  act(() => { asked = download('data', 'csv'); });
  expect(await asked).toEqual({ kind: 'asks' });
  expect(answerItemFiles()).toHaveLength(0);
  await choose();
  await vi.waitFor(() => expect(answerItemFiles()).toHaveLength(1));

  await load({ countOutputs: false });
  expect(await download('data')).toEqual({ kind: 'ok', name: 'xlsx' });
});

// Rule: QAP-C41
test('말로 받은 표가 새 창의 링크로 가거나 앞의 것이 아직 오는 중이면 실패가 아니라 그렇다고 답한다', async () => {
  ChatState.policy = { ...ChatState.policy, resultExport: true };
  DbTableView.resultRef = ITEM;
  await load({ countOutputs: false });

  let arrives!: (file: Awaited<ReturnType<typeof screenFile>>) => void;
  vi.mocked(screenFile).mockReturnValueOnce(new Promise((resolve) => { arrives = resolve; }));
  let first!: ReturnType<typeof DbExport.download>;
  act(() => { first = DbExport.download('csv'); });
  expect(await work({ action: 'download', ref: 'data', value: 'csv' })).toMatchObject({ ok: false, reason: 'on-its-way' });
  expect(answerItemFiles()).toHaveLength(1);
  await act(async () => { arrives({ blob: new Blob(['a']), filename: 'file.csv' }); await first; });

  vi.mocked(screenFile).mockRejectedValueOnce(new DataError('data.notFound', 'no such tool'));
  let did!: Awaited<ReturnType<typeof work>>;
  await act(async () => { did = await work({ action: 'download', ref: 'data', value: 'csv' }); });
  expect(did).toMatchObject({ ok: false, reason: 'opened-tab' });
  expect(opened).toHaveBeenCalledTimes(1);

  // 링크가 없는 형식은 열 것도 없다.
  DbExport.answerToolAbsent = false;
  vi.mocked(screenFile).mockRejectedValueOnce(new DataError('data.notFound', 'no such tool'));
  await act(async () => { did = await work({ action: 'download', ref: 'data', value: 'xlsx' }); });
  expect(did).toMatchObject({ ok: false, reason: 'no-file' });
  expect(opened).toHaveBeenCalledTimes(1);
});
