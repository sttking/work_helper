// Purpose: invariant — 조회마다 고르는 Universe 에서 SQL 편집기의 새 문장은 조회다(quring의 편집기는 quvi 의 ExecuteSql 로 돌고 quvi 가
// 그것을 조회로 받는다): 목적을 고르기 전에는 돌리지 않고 창을 취소하면 돌리지 않으며, 고른 목적은 그 실행 하나의 것이라 다음 질문은
// 다시 묻는다. 목적이 없어 quvi 가 받지 않은 실행(`inquiryPurpose.required`)은 그 거절을 보이고 목적 창을 연다. 고치지 않은 저장물의
// 실행은 ExecuteSql 이 아니라 묻지 않는다. 결과의 다음 쪽도 ExecuteSql 한 번이라 받기 전에 다시 묻는다. 목적을 받지 않는 Universe 는 묻지 않는다.
// Rule: IP-I7
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  runSql: vi.fn(),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { t } from '../../i18n';
import { DataError, runSql, screenAnswer, screenCall, type ScreenPending } from './data-api';
import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { DbTableView } from './db-table-view';
import { InquiryPurpose, type HeldPolicy } from './inquiry-purpose';
import { ScreenAsk } from './screen-ask';
import { ChatState } from './state';
import { UndeclaredInquiries } from './undeclared-inquiries';
import { WorkspacePanel } from './WorkspacePanel';

const OPTIONS = [{ code: 'AUDIT', name: 'Audit', reason: 'NONE' as const }];
const ASK: ScreenPending = {
  id: 'scr-s', message: 'Use the purpose Audit?',
  requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] } }, required: ['choice'] },
  state: 'st', token: 'tk', expiresAt: Date.now() + 60_000,
};

let policy: HeldPolicy;
let failed: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  InquiryPurpose.reset();
  UndeclaredInquiries.reset();
  SqlTabs.reset();
  ChatState.currentSessionId = 's1';
  DbSqlPane.running = false;
  DbSqlPane.runnable = true;
  vi.spyOn(DbSqlPane, 'readSql').mockReturnValue('SELECT 1');
  vi.spyOn(DbSqlPane, 'savedOf').mockReturnValue(null);
  failed = vi.spyOn(DbSqlPane, 'fail').mockImplementation(() => {});
  vi.mocked(runSql).mockResolvedValue({ columns: [{ name: 'n' }], rows: [[1]] });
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
  policy = { enabled: true, timing: 'AT_EACH_INQUIRY', allowChange: false, options: OPTIONS, current: null, countOutputs: false, ...next };
  await act(() => InquiryPurpose.recheck());
}

const isOpen = () => screen.queryByTestId('inquiry-purpose-modal') !== null;

async function choose() {
  fireEvent.click(screen.getByTestId('inquiry-purpose-AUDIT'));
  await act(async () => { fireEvent.click(screen.getByTestId('inquiry-purpose-confirm')); });
  await screen.findByTestId('screen-ask-message');
  await act(async () => { fireEvent.click(screen.getByTestId('screen-ask-approve')); });
}

test('편집기의 새 문장은 목적을 고르기 전에 돌지 않고, 취소하면 돌지 않으며, 고른 목적은 그 실행 하나의 것이다', async () => {
  await load({});

  let running!: Promise<void>;
  act(() => { running = DbSqlPane.run(); });
  expect(isOpen()).toBe(true);
  expect(screen.getByTestId('inquiry-purpose-for').textContent).toBe(t('chat_my.inquiryPurpose.forSql'));
  await act(async () => { fireEvent.click(screen.getByTestId('inquiry-purpose-cancel')); });
  await act(() => running);
  expect(runSql).not.toHaveBeenCalled();

  act(() => { running = DbSqlPane.run(); });
  await choose();
  await act(() => running);
  expect(vi.mocked(runSql).mock.calls).toEqual([['s1', { sql: 'SELECT 1' }, undefined]]);
  expect(InquiryPurpose.holdsQuestion(), '다음 질문은 다시 묻는다').toBe(true);
});

test('목적이 없어 quvi 가 받지 않은 실행은 그 거절을 보이고 목적 창을 연다', async () => {
  await load({ timing: 'AT_LOGIN', current: { code: 'AUDIT', name: 'Audit' } });
  vi.mocked(runSql).mockRejectedValue(new DataError('inquiryPurpose.required', 'Choose an inquiry purpose before you ask.'));
  policy = { ...policy, current: null };

  await act(() => DbSqlPane.run());

  expect(failed).toHaveBeenCalledWith('SELECT 1', 'Choose an inquiry purpose before you ask.');
  expect(isOpen()).toBe(true);
});

test('고치지 않은 저장물의 실행과 목적을 받지 않는 Universe 의 실행은 묻지 않는다', async () => {
  await load({});
  vi.mocked(DbSqlPane.savedOf).mockReturnValue({ id: 7, sql: 'SELECT 1' } as ReturnType<typeof DbSqlPane.savedOf>);
  const saved = vi.spyOn(DbSqlPane, 'runSaved').mockResolvedValue();

  await act(() => DbSqlPane.run());
  expect(isOpen()).toBe(false);
  expect(saved).toHaveBeenCalledTimes(1);

  vi.mocked(DbSqlPane.savedOf).mockReturnValue(null);
  await load({ enabled: false });
  await act(() => DbSqlPane.run());
  expect(isOpen()).toBe(false);
  expect(runSql).toHaveBeenCalledTimes(1);
});

/** 다음 쪽이 남은 편집기 결과를 본문에 띄운다. */
function showLongResult() {
  act(() => SqlTabs.captureOutcome('SELECT 1', { result: {
    columns: [{ name: 'n', dataType: '', numeric: false, groupDigits: false, comment: '' }], rows: [[1]], cursor: 'c1', hasMore: true,
  } }));
}

test('결과의 다음 쪽은 목적을 고른 뒤에 받아 이어 붙는다', async () => {
  await load({});
  showLongResult();
  vi.mocked(runSql).mockResolvedValue({ columns: [{ name: 'n' }], rows: [[2]] });

  let more!: Promise<void>;
  act(() => { more = DbTableView.loadMore(); });
  expect(screen.getByTestId('inquiry-purpose-for').textContent).toBe(t('chat_my.inquiryPurpose.forPage'));
  expect(runSql).not.toHaveBeenCalled();
  await choose();
  await act(() => more);

  expect(vi.mocked(runSql).mock.calls).toEqual([['s1', { cursor: 'c1' }, undefined]]);
  expect(DbTableView.rows).toEqual([[1], [2]]);
  expect(InquiryPurpose.holdsQuestion(), '다음 질문은 다시 묻는다').toBe(true);
});

test('다음 쪽의 목적 창을 취소하면 받지 않고, 마지막 행이라 하지 않고 까닭을 표 아래에 보인다', async () => {
  await load({});
  showLongResult();

  let more!: Promise<void>;
  act(() => { more = DbTableView.loadMore(); });
  await act(async () => { fireEvent.click(screen.getByTestId('inquiry-purpose-cancel')); });
  await act(() => more);

  expect(runSql).not.toHaveBeenCalled();
  expect(DbTableView.footer).toBe(t('chat_db.dbTableView.purposeNotChosen'));
});

test('목적이 없어 quvi 가 받지 않은 다음 쪽은 그 거절을 보이고 목적 창을 연다', async () => {
  await load({ timing: 'AT_LOGIN', current: { code: 'AUDIT', name: 'Audit' } });
  showLongResult();
  vi.mocked(runSql).mockRejectedValue(new DataError('inquiryPurpose.required', 'Choose an inquiry purpose before you ask.'));
  policy = { ...policy, current: null };

  await act(() => DbTableView.loadMore());

  expect(DbTableView.footer).toBe('Choose an inquiry purpose before you ask.');
  expect(isOpen()).toBe(true);
});
