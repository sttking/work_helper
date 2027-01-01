// Purpose: invariant — 결과 표 옆 줄은 quvi 가 새 요청을 받겠다고 한 결과에만 요청 단추를 세우고, 낸 요청이 어떻게 됐는지(대기·허가 중·
// 거절·끝남)를 그 상태대로 말한다. 요청할 수 없는 결과나 읽지 못한 결과에는 줄도 단추도 없다. 줄이 묻는 좌표는 그 답의 agent Workflow 와
// 그 안의 도구 호출·표 자리이고 quvi 의 Workflow 는 싣지 않는다. 요청은 quvi 가 묻는 물음에 사람이 승인했을 때만 쓰이고, 승인하지
// 않았으면 요청 창은 친 값을 든다. 줄의 [상세] 는 설정 ▸ 내 것의 창을 그 요청으로 연다.
// Rule: AP-I3
// web_quvi release-request-result-line.test.mjs 를 옮긴 것.
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
}));
vi.mock('../api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api')>()),
  readTable: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { t } from '../../i18n';
import { readTable } from '../api';
import { tn } from '../data/breakdown';
import type { Row } from '../reducer';
import type { TableHead } from '../types';
import { ChatResult, turnsOf } from './chat-result';
import { screenAnswer, screenCall, type ScreenPending } from './data-api';
import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { ReleaseRequests, ResultRelease, lineModel, timeOf, type ReleaseForResult, type ReleaseRef } from './release-request';
import { ScreenAsk } from './screen-ask';
import { ChatState } from './state';
import { WorkspacePanel } from './WorkspacePanel';
import { Workspace } from './workspace';

const REF: ReleaseRef = { workflowId: 'wf-1', node: 'tc-7', table: 2 };
const ASK = (message: string): ScreenPending => ({
  id: `scr-${message}`, message,
  requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] } }, required: ['choice'] },
  state: 'st', token: 'tk', expiresAt: Date.now() + 60_000,
});

let answer: ReleaseForResult = { releasable: false, refusal: null, request: null };
let fail = false;

beforeEach(() => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  ResultRelease.reset();
  ReleaseRequests.reset();
  SqlTabs.reset();
  ChatState.currentSessionId = 's1';
  // jsdom 에는 canvas 가 없다 — 표의 열 폭 재기는 이 시험 밖이다.
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  answer = { releasable: false, refusal: null, request: null };
  fail = false;
  vi.mocked(screenCall).mockImplementation(async (_s, tool) => {
    if (fail) throw new Error('boom');
    if (tool === 'release.for-result') return { result: answer };
    if (tool === 'release.request') return { pending: ASK('Ask to see the masked rows?') };
    return { result: { content: [], total: 0 } };
  });
  render(<WorkspacePanel />);
});

afterEach(cleanup);

const host = () => screen.getByTestId('db-view-release');
const text = () => screen.queryByTestId('db-view-release-text')?.textContent ?? null;
const button = () => screen.queryByTestId('db-view-release-request');
const request = (state: string, extra = {}) => ({ id: 9, state, displayState: state, createdAt: '2026-12-01T09:00:00', ...extra });

async function show(data: ReleaseForResult) {
  answer = data;
  await act(() => ResultRelease.show(REF));
}

test('요청할 수 있는 결과에 요청이 없으면 단추만 서고 줄에 글은 없다', async () => {
  await show({ releasable: true, refusal: null, request: null });

  expect(host().hidden).toBe(false);
  expect(text()).toBeNull();
  expect(button()!.textContent).toBe(t('chat_my.releaseRequest.line.request'));
  // 좌표는 그 답의 agent Workflow 와 도구 호출·표 자리 — quvi 의 Workflow 는 싣지 않는다.
  expect(vi.mocked(screenCall)).toHaveBeenLastCalledWith('s1', 'release.for-result', { node: 'tc-7', table: 2 }, 'wf-1');
});

test('요청할 수 없고 낸 요청도 없는 결과에는 줄이 서지 않는다', async () => {
  await show({ releasable: false, refusal: 'NO_APPROVAL_RULE', request: null });

  expect(host().hidden).toBe(true);
  expect(host().textContent).toBe('');
});

test('결정을 기다리는 요청은 대기라고만 말하고 다시 요청하는 단추를 세우지 않는다', async () => {
  await show({ releasable: false, refusal: 'ALREADY_REQUESTED', request: request('PENDING') });

  expect(text()).toBe(tn('chat_my.releaseRequest.line.pending', timeOf('2026-12-01T09:00:00')));
  expect(button()).toBeNull();
  expect(host().querySelector('[data-act="details"]')).toBeTruthy();
});

test('허가 중인 요청은 끝나는 때를 말하고 단추가 없다', async () => {
  await show({ releasable: false, refusal: 'ALREADY_REQUESTED', request: request('APPROVED', { permitUntil: '2026-12-08T18:30:00' }) });

  expect(text()).toBe(tn('chat_my.releaseRequest.line.approved', timeOf('2026-12-08T18:30:00')));
  expect(button()).toBeNull();
});

test('거절된 요청은 결정한 사람의 메모와 함께 말하고 다시 요청할 수 있다', async () => {
  await show({ releasable: true, refusal: null, request: request('REJECTED', { decisionNote: 'not needed' }) });

  expect(text()).toBe(tn('chat_my.releaseRequest.line.rejectedNote', 'not needed'));
  expect(button()!.textContent).toBe(t('chat_my.releaseRequest.line.again'));
});

test('결정을 못 받고 만료된 요청과 받은 허가가 끝난 것은 다른 말이고 둘 다 다시 요청할 수 있다', async () => {
  await show({ releasable: true, refusal: null, request: { ...request('EXPIRED'), state: 'PENDING' } });
  expect(text()).toBe(t('chat_my.releaseRequest.line.expiredPending'));
  expect(button()!.textContent).toBe(t('chat_my.releaseRequest.line.again'));

  await show({ releasable: true, refusal: null,
    request: { ...request('EXPIRED', { permitUntil: '2026-12-08T18:30:00' }), state: 'APPROVED' } });
  expect(text()).toBe(tn('chat_my.releaseRequest.line.ended', timeOf('2026-12-08T18:30:00')));
  expect(button()!.textContent).toBe(t('chat_my.releaseRequest.line.again'));
});

test('거둔 요청은 말할 것이 없어 처음과 같은 요청 단추만 선다', async () => {
  await show({ releasable: true, refusal: null, request: request('CANCELED') });

  expect(text()).toBeNull();
  expect(button()!.textContent).toBe(t('chat_my.releaseRequest.line.request'));
  expect(host().querySelector('[data-act="details"]')).toBeNull();
});

test('읽지 못한 결과에는 요청 단추를 세우지 않는다', async () => {
  fail = true;
  await show({ releasable: true, refusal: null, request: null });

  expect(host().hidden).toBe(true);
  expect(button()).toBeNull();
});

test('늦게 온 응답은 그 사이 다른 결과로 옮긴 줄 위에 서지 않는다', async () => {
  let release!: () => void;
  vi.mocked(screenCall).mockImplementation(() => new Promise((resolve) => {
    release = () => resolve({ result: { releasable: true, request: null } });
  }));

  let pending!: Promise<void>;
  act(() => {
    pending = ResultRelease.show(REF);
  });
  act(() => ResultRelease.hide());
  release();
  await act(() => pending);

  expect(host().hidden).toBe(true);
  expect(host().textContent).toBe('');
});

test('요청 단추는 이 결과의 좌표로 요청 창을 열고, 요청은 물음에 승인한 뒤에만 들어가며 줄이 새 상태를 다시 읽는다', async () => {
  await show({ releasable: true, refusal: null, request: null });

  fireEvent.click(button()!);
  expect(ReleaseRequests.flow!.ref).toEqual(REF);
  expect((screen.getByTestId('release-request-days') as HTMLInputElement).value).toBe('7');

  // 사유가 없으면 보내지 않는다 — 거절 사유는 창 안에 남는다.
  await act(async () => {
    fireEvent.click(screen.getByTestId('release-request-submit'));
  });
  expect(screen.getByTestId('release-request-flow').querySelector('[data-test-result]')!.textContent)
    .toBe(t('chat_my.releaseRequest.reasonRequired'));
  expect(vi.mocked(screenCall).mock.calls.some(([, tool]) => tool === 'release.request')).toBe(false);

  fireEvent.change(screen.getByTestId('release-request-reason'), { target: { value: 'month-end audit' } });
  fireEvent.change(screen.getByTestId('release-request-days'), { target: { value: '91' } });
  await act(async () => {
    fireEvent.click(screen.getByTestId('release-request-submit'));
  });
  expect(screen.getByTestId('release-request-flow').querySelector('[data-test-result]')!.textContent)
    .toBe(tn('chat_my.releaseRequest.daysInvalid', 90));

  fireEvent.change(screen.getByTestId('release-request-days'), { target: { value: '14' } });
  await act(async () => {
    fireEvent.click(screen.getByTestId('release-request-submit'));
  });
  expect((await screen.findByTestId('screen-ask-message')).textContent).toBe('Ask to see the masked rows?');
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('s1', 'release.request',
    { node: 'tc-7', table: 2, reason: 'month-end audit', days: 14 }, 'wf-1');
  expect(vi.mocked(screenAnswer)).not.toHaveBeenCalled();

  answer = { releasable: false, refusal: 'ALREADY_REQUESTED', request: request('PENDING') };
  vi.mocked(screenAnswer).mockResolvedValue({ result: request('PENDING') });
  const reads = vi.mocked(screenCall).mock.calls.filter(([, tool]) => tool === 'release.for-result').length;
  await act(async () => {
    fireEvent.click(screen.getByTestId('screen-ask-approve'));
  });

  expect(vi.mocked(screenAnswer).mock.calls[0].slice(1, 3)).toEqual(['release.request',
    { node: 'tc-7', table: 2, reason: 'month-end audit', days: 14 }]);
  expect(vi.mocked(screenAnswer).mock.calls[0][5]).toBe('wf-1');
  expect(ReleaseRequests.flow).toBeNull();
  expect(vi.mocked(screenCall).mock.calls.filter(([, tool]) => tool === 'release.for-result').length).toBe(reads + 1);
  expect(text()).toBe(tn('chat_my.releaseRequest.line.pending', timeOf('2026-12-01T09:00:00')));
});

test('요청 물음을 거절하면 아무것도 들어가지 않고 요청 창이 친 값을 든 채 남는다', async () => {
  await show({ releasable: true, refusal: null, request: null });
  fireEvent.click(button()!);
  fireEvent.change(screen.getByTestId('release-request-reason'), { target: { value: 'month-end audit' } });
  await act(async () => {
    fireEvent.click(screen.getByTestId('release-request-submit'));
  });
  await screen.findByTestId('screen-ask-message');
  vi.mocked(screenAnswer).mockResolvedValue({ result: { decision: 'decline' } });

  await act(async () => {
    fireEvent.click(screen.getByTestId('screen-ask-decline'));
  });

  expect(ReleaseRequests.flow).not.toBeNull();
  expect((screen.getByTestId('release-request-reason') as HTMLTextAreaElement).value).toBe('month-end audit');
});

test('줄의 [상세] 는 설정 ▸ 내 것의 창을 그 요청의 상세로 연다 — 거두기는 채팅에서 시킨다고 그 창이 말한다', async () => {
  const doorCalls: { name: string; arguments: Record<string, unknown> }[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    if (url === '/api/auth/token') return new Response(JSON.stringify({ accessToken: 'tok', expiresIn: 300 }), { status: 200 });
    if (url === '/api/apps/settings/tool-calls') {
      const call = JSON.parse(String(init.body)) as { name: string; arguments: Record<string, unknown> };
      doorCalls.push(call);
      const out = call.name === 'GetMyReleaseRequest' ? request('PENDING', { reason: 'month-end audit' }) : { content: [], totalElements: 0, capability: {} };
      return new Response(JSON.stringify({ status: 'done', text: 'ok', structured: out }), { status: 200 });
    }
    return new Response('{}', { status: 200 });
  }));
  await show({ releasable: false, refusal: 'ALREADY_REQUESTED', request: request('PENDING') });

  fireEvent.click(host().querySelector('[data-act="details"]')!);

  const detail = await screen.findByTestId('mine-release-detail');
  await waitFor(() => expect(detail.textContent).toContain('month-end audit'));
  expect(doorCalls.filter((c) => c.name === 'GetMyReleaseRequest')).toEqual([{ server: 'quvi-data', name: 'GetMyReleaseRequest', arguments: { id: 9 } }]);
  expect(within(detail).getByTestId('mine-release-by-chat')).toBeTruthy();
  // Nothing of it goes through the conversation's screen path.
  expect(vi.mocked(screenCall).mock.calls.some(([, tool]) => tool === 'GetMyReleaseRequest')).toBe(false);
  vi.unstubAllGlobals();
});

test('답의 표 탭이 본문에 서면 그 턴의 Workflow 와 도구 호출·표 자리로 줄을 읽고, 편집기에서 다시 돌린 결과에는 줄이 없다', async () => {
  answer = { releasable: true, refusal: null, request: null };
  vi.mocked(readTable).mockResolvedValue({ columns: [{ name: 'a' }], rows: [[1]], rowCount: 1 });
  vi.spyOn(Workspace, 'selectSql').mockReturnValue(true);
  ChatState.policy = { sqlEditor: true, sqlSteps: true, resultExport: true };
  const head = (n: number): TableHead => ({ columns: [{ name: 'a' }], rowCount: 1, sql: `SELECT ${n}` });
  const rows: Row[] = [
    { key: 'u1', workflowId: 'turn-1', entry: { type: 'userMessage', id: 'u1', text: 'q' } },
    { key: 'tc1', workflowId: 'turn-1', entry: { type: 'toolCall', id: 'node-a', name: 'AskData', state: 'ok', tables: [head(0), head(1)] } },
    { key: 'a1', workflowId: 'turn-1', entry: { type: 'agentMessage', id: 'a1', text: 'done', phase: 'final' } },
  ];
  await act(async () => {
    ChatResult.show(turnsOf(rows, null).get('turn-1')!, { reveal: true });
  });

  expect(vi.mocked(readTable)).toHaveBeenCalledWith('s1', 'turn-1', 'node-a', 1, 0);
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('s1', 'release.for-result', { node: 'node-a', table: 1 }, 'turn-1');
  expect(button()).toBeTruthy();

  // 편집기에서 다시 돌린 결과는 답의 결과가 아니다 — Permit 을 줄 범위가 없다.
  const tab = SqlTabs.active()!;
  vi.spyOn(DbSqlPane, 'readSql').mockReturnValue('SELECT 1 WHERE 1 = 1');
  await act(async () => {
    SqlTabs.loadOutcome(tab, 'SELECT 1 WHERE 1 = 1', { result: { columns: [{ name: 'a', dataType: 'INTEGER', numeric: true, groupDigits: false, comment: '' }], rows: [[2]] } });
    SqlTabs.showBody(tab);
  });
  expect(tab.releaseRef).toBeNull();
  expect(host().hidden).toBe(true);
});

test('lineModel 은 알 수 없는 상태를 말 없는 줄로 접는다', () => {
  expect(lineModel(null)).toBeNull();
  expect(lineModel({ releasable: false, request: request('SOMETHING_NEW') })).toBeNull();
});
