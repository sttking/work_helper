// Purpose: invariant — 조회마다 고르는 Universe 의 채팅 화면은 질문을 보내기 전에 매번 창을 열고, 고르면 그 보내기를 한 번만 잇는다(다음
// 보내기는 다시 묻고, 고른 목적은 접속 내내 든 목적처럼 칩으로 남지 않는다). 창을 취소하면 보내기가 접힌다. 내려받기를 조회로 세는 Universe
// 에서만 파일을 받기 전에 묻는다. 조회한 뒤에 선언하는 Universe 는 아무것도 묻지 않고 「선언 안 된 조회」 단추만 세운다. 고르는 것은 quvi
// 가 묻는 물음에 승인했을 때만이고, 턴이 실패로 끝나면 정책을 다시 읽어 목적이 없으면 창을 연다(quring에는 428 이 없다).
// Rule: IP-I7
// Rule: IP-I9
// web_quvi inquiry-purpose-timing-chat.test.mjs 를 옮긴 것 — 뒤의 넷(로그아웃 길·물음 거절·바꿀 수 없음·턴 실패)은 quring의 길이다. 답 항목
// 내려받기의 문은 inquiry-purpose-download-gate.test.tsx.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
}));
vi.mock('../../components/Toast', () => ({ showAlert: vi.fn() }));

import { t } from '../../i18n';
import { tn } from '../data/breakdown';
import type { Row } from '../reducer';
import { DataError, screenAnswer, screenCall, type ScreenPending } from './data-api';
import { InquiryPurpose, type HeldPolicy } from './inquiry-purpose';
import { InquiryPurposeChip } from './InquiryPurpose';
import { ScreenAsk } from './screen-ask';
import { turnFailed } from './session-hooks';
import { ChatState } from './state';
import { UndeclaredInquiries } from './undeclared-inquiries';
import { UndeclaredInquiriesButton } from './UndeclaredInquiries';
import { WorkspacePanel } from './WorkspacePanel';

const OPTIONS = [{ code: 'AUDIT', name: 'Audit', reason: 'NONE' as const }, { code: 'REPORT', name: 'Report', reason: 'REQUIRED' as const }];
const ASK: ScreenPending = {
  id: 'scr-p', message: 'Use the purpose Audit?',
  requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] } }, required: ['choice'] },
  state: 'st', token: 'tk', expiresAt: Date.now() + 60_000,
};

let policy: HeldPolicy;
let undeclaredTotal = 0;
let chooses: { code?: unknown; reason?: unknown }[] = [];

beforeEach(() => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  InquiryPurpose.reset();
  UndeclaredInquiries.reset();
  ChatState.currentSessionId = 's1';
  undeclaredTotal = 0;
  vi.mocked(screenCall).mockImplementation(async (_s, tool) => {
    if (tool === 'inquiry-purpose-policy') return { result: structuredClone(policy) };
    if (tool === 'inquiry-purpose.undeclared') return { result: { content: [], totalElements: undeclaredTotal } };
    if (tool === 'inquiry-purpose-choice') return { pending: ASK };
    throw new Error(`unexpected ${tool}`);
  });
  vi.mocked(screenAnswer).mockImplementation(async (_s, _tool, args, _p, answer) => {
    if (answer.content?.choice !== 'approve') return { result: { decision: 'decline' } };
    chooses.push(args);
    // 조회마다 고르는 시점에서 quvi 는 고른 것을 한 번용으로 돌려준다.
    return { result: { code: args.code, name: args.code, reason: args.reason ?? null, oneShot: policy.timing === 'AT_EACH_INQUIRY' } };
  });
  render(<><InquiryPurposeChip /><UndeclaredInquiriesButton /><WorkspacePanel /></>);
});

afterEach(cleanup);

const isOpen = () => screen.queryByTestId('inquiry-purpose-modal') !== null;
const closeX = () => screen.getByTestId('inquiry-purpose-modal').querySelector<HTMLButtonElement>('.modal__close');
const chip = () => screen.queryByTestId('inquiry-purpose-chip');
const button = () => screen.queryByTestId('undeclared-inquiries-btn');

async function load(next: Partial<HeldPolicy>) {
  policy = { enabled: true, allowChange: true, options: OPTIONS, current: null, countOutputs: false, ...next };
  chooses = [];
  await act(() => InquiryPurpose.recheck());
}

/** 목적을 고르고 [확인] — quvi 의 물음에 승인까지. */
async function choose(code: string, answer: 'approve' | 'decline' = 'approve') {
  fireEvent.click(screen.getByTestId(`inquiry-purpose-${code}`));
  await act(async () => {
    fireEvent.click(screen.getByTestId('inquiry-purpose-confirm'));
  });
  await screen.findByTestId('screen-ask-message');
  await act(async () => {
    fireEvent.click(screen.getByTestId(answer === 'approve' ? 'screen-ask-approve' : 'screen-ask-decline'));
  });
}

test('조회마다 고르는 Universe 는 보낼 때마다 창을 열고, 고르면 그 보내기를 한 번 잇고, 다음 보내기는 다시 묻는다', async () => {
  await load({ timing: 'AT_EACH_INQUIRY' });
  expect(isOpen()).toBe(false);

  let resumed = 0;
  let held = false;
  act(() => {
    held = InquiryPurpose.holdsQuestion(() => { resumed++; });
  });
  expect(held).toBe(true);
  expect(isOpen()).toBe(true);
  expect(closeX()).toBeTruthy();
  expect(screen.queryByTestId('inquiry-purpose-logout')).toBeNull();
  expect(screen.getByTestId('inquiry-purpose-for').textContent).toBe(t('chat_my.inquiryPurpose.forQuestion'));

  await choose('AUDIT');
  expect(chooses.map((c) => c.code)).toEqual(['AUDIT']);
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('s1', 'inquiry-purpose-choice', { code: 'AUDIT', reason: undefined }, undefined);
  expect(resumed).toBe(1);
  expect(isOpen()).toBe(false);
  expect(chip()).toBeNull();

  // 앞쪽 문은 지나가게만 하고, 마지막 문이 그 한 번을 쓴다.
  expect(InquiryPurpose.holdsQuestion(() => {})).toBe(false);
  expect(InquiryPurpose.holdsQuestion(() => {}, { final: true })).toBe(false);
  act(() => {
    held = InquiryPurpose.holdsQuestion(() => { resumed++; }, { final: true });
  });
  expect(held).toBe(true);
  expect(isOpen()).toBe(true);
  await act(async () => {
    fireEvent.click(screen.getByTestId('inquiry-purpose-cancel'));
  });
  expect(resumed).toBe(1);
});

test('창을 취소하면 그 보내기는 이어지지 않는다', async () => {
  await load({ timing: 'AT_EACH_INQUIRY' });
  let resumed = 0;
  act(() => {
    InquiryPurpose.holdsQuestion(() => { resumed++; });
  });
  expect(isOpen()).toBe(true);
  await act(async () => {
    fireEvent.click(closeX()!);
  });
  expect(isOpen()).toBe(false);
  expect(resumed).toBe(0);
  expect(vi.mocked(screenCall).mock.calls.some(([, tool]) => tool === 'inquiry-purpose-choice')).toBe(false);
});

test('내려받기를 조회로 세지 않으면 묻지 않고, 세면 파일을 받기 전에 묻고 취소하면 받지 않는다', async () => {
  await load({ timing: 'AT_EACH_INQUIRY', countOutputs: false });
  expect(await InquiryPurpose.beforeOutput()).toBe(true);
  expect(isOpen()).toBe(false);

  await load({ timing: 'AT_EACH_INQUIRY', countOutputs: true });
  let cancelled!: Promise<boolean>;
  act(() => {
    cancelled = InquiryPurpose.beforeOutput();
  });
  expect(isOpen()).toBe(true);
  expect(screen.getByTestId('inquiry-purpose-for').textContent).toBe(t('chat_my.inquiryPurpose.forOutput'));
  await act(async () => {
    fireEvent.click(screen.getByTestId('inquiry-purpose-cancel'));
  });
  expect(await cancelled).toBe(false);

  let chosen!: Promise<boolean>;
  act(() => {
    chosen = InquiryPurpose.beforeOutput();
  });
  expect(isOpen()).toBe(true);
  await choose('AUDIT');
  expect(await chosen).toBe(true);
});

test('조회한 뒤에 선언하는 Universe 는 묻지 않고, 선언 안 된 조회가 있으면 단추에 건수가 붙는다', async () => {
  undeclaredTotal = 3;
  await load({ timing: 'AFTER_THE_FACT', countOutputs: true });
  expect(InquiryPurpose.holdsQuestion(() => {})).toBe(false);
  expect(await InquiryPurpose.beforeOutput()).toBe(true);
  expect(isOpen()).toBe(false);
  await act(async () => {});
  expect(button()).toBeTruthy();
  expect(screen.getByTestId('undeclared-count').textContent).toBe('3');
});

test('조회한 뒤에 선언하는 Universe 가 아니거나 꺼져 있으면 단추가 서지 않는다', async () => {
  undeclaredTotal = 3;
  await load({ timing: 'AT_LOGIN', current: { code: 'AUDIT', name: 'Audit' } });
  expect(button()).toBeNull();
  await load({ timing: 'AFTER_THE_FACT', enabled: false });
  expect(button()).toBeNull();
});

test('로그인 때 한 번 고르는 Universe 는 그대로다 — 고른 목적이 없으면 닫을 수 없는 창이 열리고 고르면 칩으로 남는다', async () => {
  await load({ timing: 'AT_LOGIN' });
  expect(isOpen()).toBe(true);
  expect(closeX()).toBeNull();
  expect(InquiryPurpose.holdsQuestion(() => {})).toBe(true);

  await choose('AUDIT');
  expect(isOpen()).toBe(false);
  expect(chip()!.textContent).toContain(tn('chat_my.inquiryPurpose.chip', 'AUDIT'));
  expect(InquiryPurpose.holdsQuestion(() => {}, { final: true })).toBe(false);
});

test('고르지 않고 나가는 길은 로그아웃 하나다 — 사이드바의 로그아웃을 탄다', async () => {
  const signOut = document.createElement('button');
  signOut.dataset.testid = 'sign-out';
  const pressed = vi.fn();
  signOut.addEventListener('click', pressed);
  document.body.appendChild(signOut);
  await load({ timing: 'AT_LOGIN' });

  fireEvent.click(screen.getByTestId('inquiry-purpose-logout'));

  expect(pressed).toHaveBeenCalledTimes(1);
  signOut.remove();
});

test('물음을 거절하면 아무것도 고르지 않았고 창은 고른 것을 든 채 남는다', async () => {
  await load({ timing: 'AT_LOGIN' });
  await choose('AUDIT', 'decline');

  expect(chooses).toEqual([]);
  expect(isOpen()).toBe(true);
  expect((screen.getByTestId('inquiry-purpose-AUDIT') as HTMLInputElement).checked).toBe(true);
  expect(chip()).toBeNull();
});

test('이 접속에서 바꿀 수 없다는 거절은 web_quvi 의 문장으로 창 안에 선다', async () => {
  await load({ timing: 'AT_LOGIN', current: { code: 'AUDIT', name: 'Audit' } });
  vi.mocked(screenCall).mockImplementation(async (_s, tool) => {
    if (tool === 'inquiry-purpose-choice') throw new DataError('inquiryPurpose.alreadyChosen', 'already chosen');
    return { result: structuredClone(policy) };
  });
  act(() => InquiryPurpose.openPicker());
  fireEvent.click(screen.getByTestId('inquiry-purpose-REPORT'));
  fireEvent.change(screen.getByTestId('inquiry-purpose-reason'), { target: { value: 'month end' } });
  await act(async () => {
    fireEvent.click(screen.getByTestId('inquiry-purpose-confirm'));
  });

  expect(screen.getByTestId('inquiry-purpose-modal').querySelector('[data-test-result]')!.textContent)
    .toBe(t('error.INQUIRY_PURPOSE_ALREADY_CHOSEN'));
});

test('턴이 실패로 끝나면 정책을 다시 읽어 목적이 없으면 연다 — quring에는 428 이 없다', async () => {
  await load({ timing: 'AT_LOGIN', current: { code: 'AUDIT', name: 'Audit' } });
  expect(isOpen()).toBe(false);
  const rows: Row[] = [
    { key: 'u', workflowId: 'w1', entry: { type: 'userMessage', id: 'u', text: 'q' } },
    { key: 't', workflowId: 'w1', entry: { type: 'toolCall', id: 't', name: 'AskData', state: 'fail' } },
    { key: 'a', workflowId: 'w1', entry: { type: 'agentMessage', id: 'a', text: 'failed', phase: 'final' } },
  ];
  expect(turnFailed(rows, 'w1')).toBe(true);
  expect(turnFailed([rows[0], rows[2]], 'w1')).toBe(false);
  // 답 없이 끝난 턴도 실패다.
  expect(turnFailed([rows[0]], 'w1')).toBe(true);

  // agent 가 들고 있던 목적을 잃었다 — 다시 읽은 정책에 지금 목적이 없다.
  policy.current = null;
  await act(() => InquiryPurpose.afterTurnError());
  expect(isOpen()).toBe(true);
  expect(closeX()).toBeNull();
});
