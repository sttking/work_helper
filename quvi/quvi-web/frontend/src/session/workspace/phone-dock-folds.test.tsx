// Purpose: incident — 2026-12-26 폰에서 결과 패널을 열면 대화 띠가 화면의 3~4할을 가져가고, 키보드가 올라오거나 눕히면 그 안의 입력칸도
// 화면 밖으로 잘렸다. 띠는 한 줄로 서고, 입력칸은 사람이 [질문 입력]을 누른 동안만 선다. 실제 배치는 e2e/phone-panes.mjs 가 잰다.
// Rule: CW-I16
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../settings/api', () => ({ getSettings: vi.fn(async () => ({ applied: {} })), saveSettings: vi.fn(async () => ({})) }));
vi.mock('./policy', () => ({ loadSurfacePolicy: vi.fn(async () => {}) }));

import { SessionScreen } from '../SessionScreen';
import { Workspace } from './workspace';

let phone = true;
let push: (event: object) => void;
window.matchMedia = ((query: string) => ({ matches: phone && query.includes('767px'), addEventListener() {}, removeEventListener() {} })) as unknown as typeof window.matchMedia;

const app = () => document.querySelector<HTMLElement>('.cv')!;
const body = () => document.getElementById('chatBody')!;
const ask = () => screen.getByTestId('chat-dock-ask');

beforeEach(() => {
  phone = true;
  Workspace.reset();
  vi.stubGlobal('fetch', vi.fn(async (url: string) => (url.endsWith('/stream')
    ? new Response(new ReadableStream({ start(c) { push = (e) => c.enqueue(new TextEncoder().encode(`data: ${JSON.stringify(e)}\n\n`)); } }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } })
    : new Response('{}', { status: 200 }))));
  render(<SessionScreen id="c1" />);
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('폰에서 패널을 열면 대화는 한 줄로 접혀 입력칸이 포커스도 받지 않는다', () => {
  expect(body().hasAttribute('inert')).toBe(false);

  act(() => Workspace.open());

  expect(app().dataset.dockFolded).toBe('true');
  expect(body().hasAttribute('inert')).toBe(true);
  expect(ask().getAttribute('aria-expanded')).toBe('false');
});

test('[질문 입력]은 패널을 둔 채 입력칸을 펴고 커서를 주며, 다시 누르면 접는다', async () => {
  act(() => Workspace.open());

  fireEvent.click(ask());

  expect(Workspace.isOpen()).toBe(true);
  expect(body().hasAttribute('inert')).toBe(false);
  await waitFor(() => expect(document.activeElement).toBe(document.getElementById('questionInput')));

  fireEvent.click(ask());
  expect(app().dataset.dockFolded).toBe('true');
});

test('패널을 닫았다 다시 열면 띠는 접힌 채다', () => {
  act(() => Workspace.open());
  fireEvent.click(ask());
  fireEvent.click(screen.getByTestId('chat-dock-expand'));
  expect(body().hasAttribute('inert')).toBe(false);

  act(() => Workspace.open());

  expect(app().dataset.dockFolded).toBe('true');
});

test('넓은 화면에서는 패널이 열려도 대화가 접히지 않는다', () => {
  phone = false;

  act(() => Workspace.open());

  expect(app().dataset.dockFolded).toBe('false');
  expect(body().hasAttribute('inert')).toBe(false);
});

test('사람을 기다리는 카드가 있으면 띠가 몇 개인지 말하고, 누르면 패널을 둔 채 그 카드가 펴진다', async () => {
  act(() => Workspace.open());
  await waitFor(() => expect(push).toBeTypeOf('function'));
  await act(async () => {
    push({ seq: 1, type: 'workflow.started', workflowId: 't1' });
    push({ seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'k1', tool: 'send', summary: ['Send the report'], state: 'waiting' } });
    push({ seq: 3, type: 'session.updated', state: 'asking' });
  });
  const waits = await screen.findByTestId('dock-waiting');
  expect(waits.textContent).toContain('1');
  expect(screen.getByTestId('waiting-cards').dataset.folded).toBe('true');

  fireEvent.click(waits);

  await waitFor(() => expect(screen.getByTestId('waiting-cards').dataset.folded).toBe('false'));
  expect(Workspace.isOpen()).toBe(true);
  expect(body().hasAttribute('inert')).toBe(false);
});
