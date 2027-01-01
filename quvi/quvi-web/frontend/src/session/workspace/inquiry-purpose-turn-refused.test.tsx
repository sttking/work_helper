// Purpose: invariant — quvi 가 목적이 없어 거절한 도구 호출(`errorCode: INQUIRY_PURPOSE_REQUIRED`)이 든 턴이 끝나면, 시점이 무엇이든
// 지금 목적을 버리고 고르는 창을 연다(web_quvi 의 428 자리 — quring에는 428 이 없어 거절은 턴 안의 도구 실패로 온다). 로그인 때 고르는
// Universe 는 닫을 수 없는 창이, 조회마다 고르는 Universe 는 조회 하나의 창이 선다. 다른 실패는 정책만 다시 읽는다.
// Rule: IP-I7
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./data-api')>()),
  screenCall: vi.fn(),
  screenAnswer: vi.fn(),
}));

import type { Row } from '../reducer';
import { screenCall } from './data-api';
import { InquiryPurpose, type HeldPolicy } from './inquiry-purpose';
import { InquiryPurposeChip } from './InquiryPurpose';
import { ScreenAsk } from './screen-ask';
import { useWorkspaceSession } from './session-hooks';
import { UndeclaredInquiries } from './undeclared-inquiries';
import { WorkspacePanel } from './WorkspacePanel';

const OPTIONS = [{ code: 'AUDIT', name: 'Audit', reason: 'NONE' as const }];
let policy: HeldPolicy;

function Harness({ entries, running }: { entries: Row[]; running: string | null }) {
  useWorkspaceSession('s1', entries, running);
  return null;
}

const ask: Row = { key: 'u', workflowId: 'w1', entry: { type: 'userMessage', id: 'u', text: 'sales by region' } };
const call = (errorCode?: string): Row => ({ key: 't', workflowId: 'w1',
  entry: { type: 'toolCall', id: 't', name: 'AskData', state: 'fail', ...(errorCode ? { errorCode } : {}) } });
const said: Row = { key: 'a', workflowId: 'w1', entry: { type: 'agentMessage', id: 'a', text: 'could not', phase: 'final' } };

beforeEach(() => {
  vi.clearAllMocks();
  vi.stubGlobal('fetch', vi.fn(async () => new Response('{}', { status: 200 })));
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  ScreenAsk.reset();
  InquiryPurpose.reset();
  UndeclaredInquiries.reset();
  vi.mocked(screenCall).mockImplementation(async (_s, tool) => (tool === 'inquiry-purpose-policy'
    ? { result: structuredClone(policy) } : { result: {} }));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const isOpen = () => screen.queryByTestId('inquiry-purpose-modal') !== null;

/** 턴 하나가 돌다가 끝난다 — 끝난 턴의 줄로. */
async function turn(rows: Row[]) {
  const view = render(<><Harness entries={[ask]} running="w1" /><InquiryPurposeChip /><WorkspacePanel /></>);
  await act(() => InquiryPurpose.reading);
  expect(isOpen()).toBe(false);
  vi.mocked(screenCall).mockClear();
  await act(async () => {
    view.rerender(<><Harness entries={rows} running={null} /><InquiryPurposeChip /><WorkspacePanel /></>);
  });
  await act(() => InquiryPurpose.reading);
}

test('로그인 때 고르는 Universe — 목적이 없어 거절된 턴 뒤에는 지금 목적을 버리고 닫을 수 없는 창이 열린다', async () => {
  policy = { enabled: true, timing: 'AT_LOGIN', allowChange: false, options: OPTIONS, current: { code: 'AUDIT', name: 'Audit' } };
  await turn([ask, call('INQUIRY_PURPOSE_REQUIRED'), said]);

  expect(isOpen()).toBe(true);
  expect(screen.getByTestId('inquiry-purpose-modal').querySelector('.modal__close')).toBeNull();
  expect(screen.queryByTestId('inquiry-purpose-logout')).toBeTruthy();
  // 정책도 다시 읽는다.
  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('s1', 'inquiry-purpose-policy');
});

test('조회마다 고르는 Universe — 목적이 없어 거절된 턴 뒤에는 조회 하나의 창이 열리고 들고 있던 한 번은 버린다', async () => {
  policy = { enabled: true, timing: 'AT_EACH_INQUIRY', allowChange: false, options: OPTIONS, current: null };
  InquiryPurpose.grantedAt = Date.now();
  await turn([ask, call('INQUIRY_PURPOSE_REQUIRED'), said]);

  expect(isOpen()).toBe(true);
  expect(screen.queryByTestId('inquiry-purpose-cancel')).toBeTruthy();
  expect(InquiryPurpose.grantedAt).toBe(0);
});

test('다른 까닭의 실패는 정책만 다시 읽고 — 목적이 남아 있으면 창이 서지 않는다', async () => {
  policy = { enabled: true, timing: 'AT_EACH_INQUIRY', allowChange: false, options: OPTIONS, current: null };
  await turn([ask, call(), said]);

  expect(vi.mocked(screenCall)).toHaveBeenCalledWith('s1', 'inquiry-purpose-policy');
  expect(isOpen()).toBe(false);
});
