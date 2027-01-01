// Purpose: invariant — 조회 목적 창은 [변경] 으로 다시 연 뒤 고른 목적이나 사유를 바꾼 채 X·배경을 누르면 버리겠다고 답하기
// 전까지 닫히지 않고, 손대지 않았으면 묻지 않고 곧바로 닫힌다. 창 안에서 누르고 배경에서 뗀 끌기는 닫지 않는다. 고른 목적이 아직 없으면
// 어느 손짓에도 닫히지 않고, 머리를 끌어 옮길 수도 없다.
// Rule: UX-I25
// web_quvi inquiry-purpose-holds-dismiss.test.mjs 를 옮긴 것.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
}));
vi.mock('../../components/ConfirmDialog', () => ({ confirmDialog: vi.fn() }));

import { confirmDialog } from '../../components/ConfirmDialog';
import { screenCall } from './data-api';
import { InquiryPurpose, type HeldPolicy } from './inquiry-purpose';
import { InquiryPurposeChip } from './InquiryPurpose';
import { ScreenAsk } from './screen-ask';
import { ChatState } from './state';
import { UndeclaredInquiries } from './undeclared-inquiries';
import { WorkspacePanel } from './WorkspacePanel';

const POLICY: HeldPolicy = {
  enabled: true, allowChange: true,
  options: [{ code: 'AUDIT', name: 'Audit', reason: 'REQUIRED' }, { code: 'REPORT', name: 'Report', reason: 'OPTIONAL' }],
  current: { code: 'AUDIT', name: 'Audit', reason: 'quarterly check' },
};

let policy: HeldPolicy = POLICY;
let asked = 0;
let pendingAnswer: ((discard: boolean) => void) | null = null;

beforeEach(async () => {
  vi.clearAllMocks();
  ScreenAsk.reset();
  InquiryPurpose.reset();
  UndeclaredInquiries.reset();
  ChatState.currentSessionId = 's1';
  policy = POLICY;
  vi.mocked(screenCall).mockImplementation(async () => ({ result: structuredClone(policy) }));
  vi.mocked(confirmDialog).mockImplementation(() => {
    asked++;
    return new Promise((resolve) => { pendingAnswer = resolve; });
  });
  render(<><InquiryPurposeChip /><WorkspacePanel /></>);
  await act(() => InquiryPurpose.recheck());
});

afterEach(cleanup);

const tick = () => act(async () => {});
const modal = () => screen.queryByTestId('inquiry-purpose-modal');
const isOpen = () => modal() !== null;
const reason = () => screen.getByTestId('inquiry-purpose-reason') as HTMLTextAreaElement;

async function reopen() {
  asked = 0;
  fireEvent.click(screen.getByTestId('inquiry-purpose-change'));
  expect(isOpen()).toBe(true);
  expect(reason().value).toBe('quarterly check');
}

const GESTURES: [string, () => void][] = [
  ['X', () => fireEvent.click(modal()!.querySelector('.modal__close')!)],
  ['배경', () => {
    fireEvent.mouseDown(modal()!);
    fireEvent.click(modal()!);
  }],
];

const EDITS: [string, () => void][] = [
  ['사유를', () => fireEvent.change(reason(), { target: { value: 'quarterly check, region 3' } })],
  ['목적을', () => fireEvent.click(screen.getByTestId('inquiry-purpose-REPORT'))],
];

for (const [name, dismiss] of GESTURES) {
  test(`고친 사유를 든 채 ${name} 을 누르면 버리겠다고 답하기 전까지 닫히지 않는다`, async () => {
    await reopen();
    fireEvent.change(reason(), { target: { value: 'quarterly check, region 3' } });
    dismiss();
    await tick();
    expect(asked).toBe(1);
    expect(isOpen()).toBe(true);

    pendingAnswer!(false);
    await tick();
    expect(isOpen()).toBe(true);
    expect(reason().value).toBe('quarterly check, region 3');

    dismiss();
    await tick();
    pendingAnswer!(true);
    await tick();
    expect(isOpen()).toBe(false);
  });

  test(`손대지 않았으면 ${name} 에 묻지 않고 닫힌다`, async () => {
    await reopen();
    dismiss();
    await tick();
    expect(asked).toBe(0);
    expect(isOpen()).toBe(false);
  });
}

for (const [name, edit] of EDITS) {
  test(`${name} 바꾼 것도 닫기 전에 묻는다`, async () => {
    await reopen();
    edit();
    fireEvent.click(modal()!.querySelector('.modal__close')!);
    await tick();
    expect(asked).toBe(1);
    pendingAnswer!(true);
    await tick();
    expect(isOpen()).toBe(false);
  });
}

test('창 안에서 누르고 배경에서 뗀 끌기는 닫지 않는다', async () => {
  await reopen();
  fireEvent.mouseDown(reason());
  fireEvent.click(modal()!);
  await tick();
  expect(asked).toBe(0);
  expect(isOpen()).toBe(true);
  fireEvent.click(modal()!.querySelector('.modal__close')!);
  await tick();
  expect(isOpen()).toBe(false);
});

test('고른 목적이 아직 없으면 X·배경·Esc 어느 쪽에도 닫히지 않고 끌어 옮길 수도 없다', async () => {
  asked = 0;
  policy = { ...structuredClone(POLICY), current: null };
  await act(() => InquiryPurpose.recheck());
  expect(isOpen()).toBe(true);
  expect(modal()!.querySelector('.modal__close')).toBeNull();
  for (const [, dismiss] of GESTURES.slice(1)) {
    dismiss();
    await tick();
  }
  fireEvent.keyDown(modal()!, { key: 'Escape' });
  await tick();
  expect(asked).toBe(0);
  expect(isOpen()).toBe(true);
  // 옮긴 창은 막을 걷어 뒤 화면이 눌린다 — 머리가 끌기 손잡이가 아니다.
  expect(modal()!.querySelector('.modal__header--grip')).toBeNull();
});
