// Purpose: invariant — 조회한 뒤에 선언하는 Universe 의 「선언 안 된 조회」 창은 고른 조회의 키를 한 번의 선언(목적 하나, 필요하면 이용 사유)으로
// quvi 에 돌려주고, 아무것도 안 골랐거나 목적을 안 골랐거나 사유가 필수인데 비었거나 한 번에 받는 상한(500)을 넘으면 보내지 않는다. 선언은
// quvi 가 묻는 물음에 사람이 승인했을 때만 쓰이고, 선언한 뒤에는 목록을 다시 읽는다. 승인하지 않았으면 고른 것과 사유가 그대로 남는다.
// Rule: IP-I8
// web_quvi undeclared-inquiries-declare.test.mjs 를 옮긴 것(사후 선언 단추가 서고 서지 않는 것은 inquiry-purpose-timing-chat.test.tsx).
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
import { screenAnswer, screenCall, type ScreenArguments, type ScreenPending } from './data-api';
import { InquiryPurpose } from './inquiry-purpose';
import { ScreenAsk } from './screen-ask';
import { ChatState } from './state';
import { MAX_KEYS, PAGE_SIZE, UndeclaredInquiries, badgeText, isAfterTheFact, type PurposePolicy } from './undeclared-inquiries';
import { UndeclaredInquiriesButton } from './UndeclaredInquiries';
import { WorkspacePanel } from './WorkspacePanel';

const OPTIONS = [{ code: 'AUDIT', name: 'Audit', reason: 'NONE' as const }, { code: 'REPORT', name: 'Report', reason: 'REQUIRED' as const }];
const row = (n: number, kind = 'QUESTION') => ({ key: kind === 'QUESTION' ? `Q:wf${n}` : `I:${n}`, kind, workflowId: `wf${n}`,
  occurredAt: '2026-12-01T09:00:00', preview: `question ${n}`, fileFormat: kind === 'DOWNLOAD' ? 'csv' : null });

const PENDING: ScreenPending = {
  id: 'scr-9', message: 'Declare the purpose Report for 2 inquiries?',
  requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] } }, required: ['choice'] },
  state: 'st', token: 'tk', expiresAt: Date.now() + 60_000,
};

let policy: PurposePolicy = { enabled: true, timing: 'AFTER_THE_FACT', options: OPTIONS };
let remaining = [row(1), row(2), row(3, 'DOWNLOAD')];
let declarations: ScreenArguments[] = [];

beforeEach(() => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  InquiryPurpose.reset();
  UndeclaredInquiries.reset();
  ChatState.currentSessionId = 's1';
  policy = { enabled: true, timing: 'AFTER_THE_FACT', options: OPTIONS };
  remaining = [row(1), row(2), row(3, 'DOWNLOAD')];
  declarations = [];
  vi.mocked(screenCall).mockImplementation(async (_s, tool, args = {}) => {
    if (tool === 'inquiry-purpose-policy') return { result: policy };
    if (tool === 'inquiry-purpose.undeclared') {
      const size = Number(args.size);
      const from = Number(args.page) * size;
      return { result: { content: remaining.slice(from, from + size), totalElements: remaining.length } };
    }
    if (tool === 'inquiry-purpose.declare') return { pending: PENDING };
    throw new Error(`unexpected ${tool}`);
  });
  vi.mocked(screenAnswer).mockImplementation(async (_s, _tool, args, _p, answer) => {
    if (answer.content?.choice !== 'approve') return { result: { decision: 'decline' } };
    declarations.push(args);
    const keys = args.keys as string[];
    remaining = remaining.filter((r) => !keys.includes(r.key));
    return { result: { code: args.code, declared: keys.length } };
  });
});

afterEach(cleanup);

async function mount() {
  render(<><UndeclaredInquiriesButton /><WorkspacePanel /></>);
  await act(() => InquiryPurpose.recheck());
}

const error = () => document.querySelector('.undeclared-modal [data-test-result]:not([hidden])')?.textContent ?? '';
const box = (key: string) => document.querySelector<HTMLInputElement>(`#undeclaredList input[data-key="${key}"]`)!;
const keysShown = () => [...document.querySelectorAll('#undeclaredList input[data-key]')].map((i) => i.getAttribute('data-key'));

async function declare() {
  await act(async () => {
    fireEvent.click(screen.getByTestId('undeclared-declare'));
  });
}

test('단추는 사후 선언 Universe 에서만 서고 건수가 붙는다', async () => {
  await mount();

  expect(screen.getByTestId('undeclared-inquiries-btn')).toBeTruthy();
  expect(screen.getByTestId('undeclared-count').textContent).toBe('3');
  expect(badgeText(0)).toBe('');
  expect(badgeText(120)).toBe('99+');
  expect(isAfterTheFact({ enabled: true, timing: 'AT_LOGIN' })).toBe(false);
  expect(isAfterTheFact({ enabled: false, timing: 'AFTER_THE_FACT' })).toBe(false);
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('s1', 'inquiry-purpose.undeclared', { page: 0, size: 1 });
});

test('고른 조회들의 키가 목적 하나와 함께 한 번의 선언으로 가고, 승인한 뒤에만 쓰이며, 선언한 줄은 목록에서 빠진다', async () => {
  await mount();
  await act(async () => {
    fireEvent.click(screen.getByTestId('undeclared-inquiries-btn'));
  });
  expect(keysShown()).toEqual(['Q:wf1', 'Q:wf2', 'I:3']);

  // 아무것도 안 골랐다
  await declare();
  expect(error()).toBe(t('chat_my.inquiryPurpose.undeclared.pickSome'));
  expect(vi.mocked(screenCall).mock.calls.some(([, tool]) => tool === 'inquiry-purpose.declare')).toBe(false);

  fireEvent.click(box('Q:wf1'));
  fireEvent.click(box('I:3'));
  // 목적을 안 골랐다
  await declare();
  expect(error()).toBe(t('chat_my.inquiryPurpose.pickOne'));

  fireEvent.click(screen.getByTestId('undeclared-purpose-REPORT'));
  // 사유가 필수인데 비었다
  await declare();
  expect(error()).toBe(t('chat_my.inquiryPurpose.reasonRequired'));
  expect(vi.mocked(screenCall).mock.calls.some(([, tool]) => tool === 'inquiry-purpose.declare')).toBe(false);

  fireEvent.change(screen.getByTestId('undeclared-reason'), { target: { value: 'monthly review' } });
  await declare();
  // 누름은 묻기만 한다 — quvi 의 물음이 서고, 답하기 전에는 아무것도 쓰이지 않았다.
  expect((await screen.findByTestId('screen-ask-message')).textContent).toBe(PENDING.message);
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('s1', 'inquiry-purpose.declare',
    { code: 'REPORT', reason: 'monthly review', keys: ['Q:wf1', 'I:3'] }, undefined);
  expect(declarations).toEqual([]);

  await act(async () => {
    fireEvent.click(screen.getByTestId('screen-ask-approve'));
  });
  expect(declarations).toEqual([{ code: 'REPORT', reason: 'monthly review', keys: ['Q:wf1', 'I:3'] }]);
  expect(keysShown()).toEqual(['Q:wf2']);
  expect(screen.getByTestId('undeclared-count').textContent).toBe('1');
});

test('물음을 거절하면 아무것도 선언되지 않고 고른 것과 사유가 그대로 남는다', async () => {
  await mount();
  await act(async () => {
    fireEvent.click(screen.getByTestId('undeclared-inquiries-btn'));
  });
  fireEvent.click(box('Q:wf2'));
  fireEvent.click(screen.getByTestId('undeclared-purpose-REPORT'));
  fireEvent.change(screen.getByTestId('undeclared-reason'), { target: { value: 'audit' } });
  await declare();
  await screen.findByTestId('screen-ask-message');

  await act(async () => {
    fireEvent.click(screen.getByTestId('screen-ask-decline'));
  });

  expect(vi.mocked(screenAnswer).mock.calls[0][4]).toEqual({ action: 'accept', content: { choice: 'decline' } });
  expect(declarations).toEqual([]);
  expect(keysShown()).toEqual(['Q:wf1', 'Q:wf2', 'I:3']);
  expect(box('Q:wf2').checked).toBe(true);
  expect((screen.getByTestId('undeclared-reason') as HTMLTextAreaElement).value).toBe('audit');
});

test('한 쪽보다 많으면 더 보기가 다음 쪽을 잇고, 다 읽으면 걷힌다', async () => {
  remaining = Array.from({ length: PAGE_SIZE + 1 }, (_, i) => row(i + 10));
  await mount();
  await act(async () => {
    fireEvent.click(screen.getByTestId('undeclared-inquiries-btn'));
  });
  expect(keysShown()).toHaveLength(PAGE_SIZE);
  await act(async () => {
    fireEvent.click(screen.getByTestId('undeclared-more'));
  });
  expect(keysShown()).toEqual(remaining.map((r) => r.key));
  expect(screen.queryByTestId('undeclared-more')).toBeNull();
});

test('한 번에 받는 상한을 넘게 고르면 보내지 않고 알린다', async () => {
  await mount();
  await act(async () => {
    fireEvent.click(screen.getByTestId('undeclared-inquiries-btn'));
  });
  // 상한은 고른 수로 따진다 — 줄 501개를 그리는 대신 고른 것만 그만큼 둔다.
  act(() => {
    Array.from({ length: MAX_KEYS + 1 }, (_, i) => UndeclaredInquiries.toggle(`Q:wf${i + 10}`, true));
  });
  fireEvent.click(screen.getByTestId('undeclared-purpose-AUDIT'));
  await declare();

  expect(error()).toBe(tn('chat_my.inquiryPurpose.undeclared.tooMany', MAX_KEYS));
  expect(vi.mocked(screenCall).mock.calls.some(([, tool]) => tool === 'inquiry-purpose.declare')).toBe(false);

  act(() => UndeclaredInquiries.toggle('Q:wf10', false));
  await declare();
  expect(vi.mocked(screenCall).mock.calls.some(([, tool]) => tool === 'inquiry-purpose.declare')).toBe(true);
});
